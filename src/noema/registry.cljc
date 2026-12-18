(ns noema.registry
  "Immutable entity registries indexed by ID, semantic key, type and tag."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            #?(:clj [clojure.java.io :as io])
            [noema.specs :as specs]))

(defn- invoke-function
  [{:keys [id key impl]} arg]
  (when-not impl
    (throw (ex-info "missing function implementation"
                    {:error :missing-implementation :id id :key key})))
  (impl arg))

(def ^:private empty-registry
  {:types {:execution-function {:key :execution-function
                                :schema (s/get-spec ::specs/execution-function)
                                :invoke invoke-function}}
   :entities {}
   :key->type->ids {}
   :type->ids {}
   :tag->ids {}})

(defonce ^:private *registry (atom empty-registry))

(defn reset-registry!
  "Test helper — clear the global registry."
  []
  (reset! *registry empty-registry))

(defn- canonical-id
  [id]
  (if (and (string? id) (= 36 (count id)))
    (or (parse-uuid id) id)
    id))

(defn normalize-entity
  "Normalize UUID strings and assign a fresh UUID to keyed declarations without an ID."
  [entity]
  (cond
    (not (map? entity)) entity
    (contains? entity :id) (update entity :id canonical-id)
    (simple-keyword? (:key entity)) (assoc entity :id (random-uuid))
    :else entity))

(defn- unique-id [ref matches]
  (let [ids (first (vals matches))]
    (cond
      (empty? matches) (canonical-id ref)
      (= 1 (count matches) (count ids)) (first ids)
      :else (throw (ex-info "ambiguous entity key"
                            {:error :ambiguous-key :key ref :candidates matches})))))

(defn resolve-id
  "Resolve a key within a type, or across types if unambiguous.
  Keep unknown references intact for dependency and binding diagnostics."
  ([registry ref]
   (unique-id ref (get-in registry [:key->type->ids ref])))
  ([registry type ref]
   (unique-id ref (select-keys (get-in registry [:key->type->ids ref]) [type]))))

(defn validate-entity!
  "Check a normalized descriptor against the common fields and the local type's schema."
  [registry entity]
  (let [schema (get-in registry [:types (:type entity) :schema])
        context {:error :invalid-entity :id (:id entity) :type (:type entity) :key (:key entity)}]
    (when-not (s/valid? ::specs/entity entity)
      (throw (ex-info "invalid noema entity"
                      (assoc context :explain (specs/explain ::specs/entity entity)))))
    (when schema
      (let [valid? (try
                     (if (s/spec? schema) (s/valid? schema entity) (schema entity))
                     (catch #?(:clj Exception :cljs :default) ex
                       (throw (ex-info "entity validation failed" context ex))))]
        (when-not valid?
          (throw (ex-info "entity failed its type schema"
                          (cond-> context
                            (s/spec? schema) (assoc :explain (specs/explain schema entity)))))))))
  entity)

(defn register-type
  "Register a trusted type in this registry. Its optional :schema validates
  descriptors and :invoke takes [entity arg]. Validate existing entities too."
  [registry definition]
  (when-not (s/valid? ::specs/type-definition definition)
    (throw (ex-info "invalid type definition"
                    {:error :invalid-type :explain (specs/explain ::specs/type-definition definition)})))
  (let [k (:key definition)]
    (when (contains? (:types registry) k)
      (throw (ex-info "type already registered" {:error :duplicate-type :type k})))
    (let [updated (assoc-in registry [:types k] definition)]
      (doseq [id (get-in registry [:type->ids k])]
        (validate-entity! updated (get-in registry [:entities id])))
      updated)))

(defn- index-entity
  [registry descriptor merging?]
  (let [{:keys [id key type tags] :as entity}
        (validate-entity! registry (normalize-entity descriptor))
        entities (:entities registry)
        by-key (:key->type->ids registry)]
    (when (contains? entities id)
      (throw (ex-info "duplicate entity id" {:id id})))
    (when (and key (not merging?) (get-in by-key [key type]))
      (throw (ex-info "duplicate entity key"
                      {:key key :type type :id id})))
    (let [registry (-> registry
                       (assoc-in [:entities id] entity)
                       (update-in [:type->ids type] (fnil conj #{}) id))
          registry (if key
                     (update-in registry [:key->type->ids key type] (fnil conj #{}) id)
                     registry)]
      (reduce (fn [r tag]
                (update-in r [:tag->ids tag] (fnil conj #{}) id))
              registry tags))))

(defn register
  "Register a descriptor locally. Keys are unique per type. An omitted ID is
  generated in memory. Use publish! to preserve it across reloads."
  [registry descriptor]
  (index-entity registry descriptor false))

(defn entities->registry
  "Build an independent registry from descriptors without requiring implementations."
  [entity-seq]
  (reduce register empty-registry entity-seq))

#?(:clj
   (defn- read-vector [reader path]
     (let [eof (Object.)
           data (edn/read {:eof eof} reader)]
       (when-not (and (vector? data) (identical? eof (edn/read {:eof eof} reader)))
         (throw (ex-info "expected one EDN vector" {:path path :error :bad-edn-shape})))
       (doseq [[index entity] (map-indexed vector data)]
         (when (and (map? entity) (contains? entity :impl))
           (throw (ex-info "implementations must be bound by the host"
                           {:path path :index index :error :embedded-implementation}))))
       data)))

(defn read-edn-entities
  "Read one vector of declarations from a classpath resource or file, without binding code."
  [path]
  #?(:clj
     (try
       (let [source (or (when (string? path) (io/resource path)) (io/file path))]
         (with-open [r (java.io.PushbackReader. (io/reader source :encoding "UTF-8"))]
           (read-vector r path)))
       (catch clojure.lang.ExceptionInfo e (throw e))
       (catch Exception e
         (throw (ex-info "cannot read registry EDN" {:path path :error :invalid-edn} e))))
     :cljs (throw (ex-info "read-edn-entities is CLJ/bb only" {:path path}))))

(defn- resolve-deps
  "Resolve local function references before their keys can become ambiguous."
  [registry entity]
  (if (and (= :execution-function (:type entity))
           (seq (:deps entity)))
    (update entity :deps
            #(into #{} (map (partial resolve-id registry :execution-function)) %))
    entity))

#?(:clj
   (defn- previous-publication [file]
     (if (.exists file)
       (let [data (read-edn-entities file)]
         (when-not (every? :id data)
           (throw (ex-info "expected published entities with IDs" {:file file})))
         (entities->registry data))
       empty-registry)))

#?(:clj
   (defn- published-entity [previous descriptor]
     (let [{:keys [key type]} descriptor
           id (first (get-in previous [:key->type->ids key type]))]
       (when (and (map? descriptor) (contains? descriptor :impl))
         (throw (ex-info "publish declarations before attaching implementations" {:key key})))
       (when (and id (contains? descriptor :id)
                  (not= id (canonical-id (:id descriptor))))
         (throw (ex-info "conflicting published ID" {:key key :type type :expected id})))
       (normalize-entity (if id (assoc descriptor :id id) descriptor)))))

#?(:clj
   (defn- write-publication! [file entities]
     (let [text (binding [*print-length* nil *print-level* nil *print-namespace-maps* false
                          *print-meta* false *print-dup* false]
                  (prn-str entities))]
       (when-not (= entities (edn/read-string text))
         (throw (ex-info "entities must round-trip as EDN" {:file file})))
       (io/make-parents file)
       (let [tmp (java.io.File/createTempFile ".noema-" ".edn" (.getParentFile file))]
         (try
           (spit tmp text :encoding "UTF-8")
           (java.nio.file.Files/move
            (.toPath tmp) (.toPath file)
            (into-array java.nio.file.CopyOption
                        [java.nio.file.StandardCopyOption/ATOMIC_MOVE
                         java.nio.file.StandardCopyOption/REPLACE_EXISTING]))
           (finally (.delete tmp)))))))

#?(:clj
   (defn publish!
     "Write a complete set of declarations to a separate EDN file and return
     its registry. Reuse IDs by type and key from this file on subsequent calls.
     An optional first registry provides only its trusted types. Keep one writer per file."
     ([descriptors target] (publish! empty-registry descriptors target))
     ([registry descriptors target]
      (when-not (sequential? descriptors)
        (throw (ex-info "expected a sequence of declarations" {:target target})))
      (locking #'publish!
        (let [file (.getAbsoluteFile (io/file target))
              previous (previous-publication file)
              assigned (mapv (partial published-entity previous) descriptors)
              local (entities->registry assigned)
              published (mapv (partial resolve-deps local) assigned)
              base (assoc empty-registry :types (:types registry))
              result (reduce register base published)]
          (write-publication! file published)
          result)))))

(defn attach-impls
  "Attach implementations by ID or semantic key. Only execution functions need
  bindings. Reject unknown, non-function and duplicate targets in both modes."
  ([registry id->impl]
   (attach-impls registry id->impl true))
  ([registry id->impl require-complete?]
   (let [function-ids (get-in registry [:type->ids :execution-function] #{})
         bindings (reduce-kv
                   (fn [m ref impl]
                     (let [id (resolve-id registry :execution-function ref)]
                       (when (contains? m id)
                         (throw (ex-info "duplicate implementation" {:id id})))
                       (assoc m id impl)))
                   {} id->impl)
         impl-ids (set (keys bindings))
         missing (when require-complete? (set/difference function-ids impl-ids))
         orphan (set/difference impl-ids function-ids)]
     (when (seq missing)
       (throw (ex-info "entities missing impl" {:missing missing})))
     (when (seq orphan)
       (throw (ex-info "impls with no entity" {:orphan orphan})))
     (reduce-kv (fn [r id impl]
                  (assoc-in r [:entities id :impl] impl))
                registry bindings))))

(defn merge-registries
  "Later IDs win. Shared type definitions must agree. Validate the winning entities
  against the combined types and use IDs for ambiguous keys."
  [& regs]
  (let [types (apply merge-with
                     (fn [a b]
                       (if (= a b)
                         a
                         (throw (ex-info "conflicting type definitions"
                                         {:error :conflicting-type :type (:key a)}))))
                     (:types empty-registry) (map :types regs))
        groups (for [r regs]
                 (update-vals (:entities r) (partial resolve-deps r)))]
    (reduce #(index-entity %1 %2 true)
            (assoc empty-registry :types types)
            (vals (apply merge groups)))))

(defn install!
  [registry]
  (reset! *registry registry)
  registry)

(defn current [] @*registry)

(defn entity
  "Look up a UUID or semantic key. Return nil if absent.
  Supply the type when multiple types share a key."
  ([id] (entity (current) id))
  ([registry id]
   (get-in registry [:entities (resolve-id registry id)]))
  ([registry type ref]
   (let [e (get-in registry [:entities (resolve-id registry type ref)])]
     (when (= type (:type e)) e))))

(defn of-type
  "Return the entities of a given type, or an empty vector."
  ([type] (of-type (current) type))
  ([registry type]
   (mapv (:entities registry)
         (get-in registry [:type->ids type]))))

(defn tagged
  ([tag] (tagged (current) tag))
  ([registry tag]
   (mapv (:entities registry)
         (get-in registry [:tag->ids tag]))))

#?(:clj
   (defn collect-source-vars
     "Collect annotated Vars for one set of declarations. Reject competing bindings."
     [ns-syms]
     (reduce
      (fn [bindings v]
        (if-let [ref (:id (meta v))]
          (do
            (when (or (:macro (meta v)) (not (bound? v)) (not (fn? @v)))
              (throw (ex-info "expected an annotated public function"
                              {:id ref :var (symbol v)})))
            (when (contains? bindings ref)
              (throw (ex-info "duplicate implementation" {:id ref})))
            (assoc bindings ref v))
          bindings))
      {}
      (mapcat (fn [ns-sym]
                (require ns-sym)
                (vals (ns-publics ns-sym)))
              (distinct ns-syms)))))

#?(:clj
   (defn bind-sources
     "Bind all execution functions to annotated public Vars in trusted namespaces.
     Return a new local registry. The original registry and current installation stay intact."
     [registry ns-syms]
     (attach-impls registry (collect-source-vars ns-syms))))

#?(:clj
   (defn load-registry
     "Load a local registry from EDN. With trusted namespaces, also require a
     complete set of implementations. Neither arity installs the registry."
     ([edn-paths]
      (entities->registry (mapcat read-edn-entities edn-paths)))
     ([edn-paths ns-syms]
      (bind-sources (load-registry edn-paths) ns-syms))))

#?(:clj
   (defn load!
     "Load and bind locally, then install the completed registry."
     [edn-paths ns-syms]
     (install! (load-registry edn-paths ns-syms))))
