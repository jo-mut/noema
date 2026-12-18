(ns noema.registry
  "Immutable entity registries indexed by ID, semantic key, type and tag."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            #?(:clj [clojure.java.io :as io])
            [noema.specs]))

(def ^:private empty-registry
  {:noema.registry/entities {}
   :noema.registry/key->type->ids {}
   :noema.registry/type->ids {}
   :noema.registry/tag->ids {}})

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
    (contains? entity :noema.entity/id) (update entity :noema.entity/id canonical-id)
    (keyword? (:noema.entity/key entity)) (assoc entity :noema.entity/id (random-uuid))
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
   (unique-id ref (get-in registry [:noema.registry/key->type->ids ref])))
  ([registry type ref]
   (unique-id ref (select-keys (get-in registry [:noema.registry/key->type->ids ref]) [type]))))

(defn- validate-entity!
  [e]
  (when-not (s/valid? :noema/entity e)
    (throw (ex-info "invalid noema entity"
                    {:noema.check/explain (s/explain-data :noema/entity e)
                     :noema.entity/id (:noema.entity/id e)})))
  e)

(defn- index-entity
  [registry descriptor merging?]
  (let [{:noema.entity/keys [id key type tags] :as entity}
        (validate-entity! (normalize-entity descriptor))
        entities (:noema.registry/entities registry)
        by-key (:noema.registry/key->type->ids registry)]
    (when (or (contains? entities id) (contains? by-key id))
      (throw (ex-info "duplicate entity id" {:noema.entity/id id})))
    (when (and key (or (= key id) (contains? entities key)
                       (and (not merging?) (get-in by-key [key type]))))
      (throw (ex-info "duplicate entity key"
                      {:noema.entity/key key :noema.entity/type type :noema.entity/id id})))
    (let [registry (-> registry
                       (assoc-in [:noema.registry/entities id] entity)
                       (update-in [:noema.registry/type->ids type] (fnil conj #{}) id))
          registry (if key
                     (update-in registry [:noema.registry/key->type->ids key type] (fnil conj #{}) id)
                     registry)]
      (reduce (fn [r tag]
                (update-in r [:noema.registry/tag->ids tag] (fnil conj #{}) id))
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
         (when (and (map? entity) (contains? entity :noema.entity/impl))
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
  (if (and (= :noema.type/execution-function (:noema.entity/type entity))
           (seq (:noema.entity/deps entity)))
    (update entity :noema.entity/deps
            #(into #{} (map (partial resolve-id registry :noema.type/execution-function)) %))
    entity))

#?(:clj
   (defn- previous-publication [file]
     (if (.exists file)
       (let [data (read-edn-entities file)]
         (when-not (every? :noema.entity/id data)
           (throw (ex-info "expected published entities with IDs" {:file file})))
         (entities->registry data))
       empty-registry)))

#?(:clj
   (defn- published-entity [previous descriptor]
     (let [{:noema.entity/keys [key type]} descriptor
           id (first (get-in previous [:noema.registry/key->type->ids key type]))]
       (when (and (map? descriptor) (contains? descriptor :noema.entity/impl))
         (throw (ex-info "publish declarations before attaching implementations" {:key key})))
       (when (and id (contains? descriptor :noema.entity/id)
                  (not= id (canonical-id (:noema.entity/id descriptor))))
         (throw (ex-info "conflicting published ID" {:key key :type type :expected id})))
       (normalize-entity (if id (assoc descriptor :noema.entity/id id) descriptor)))))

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
     Keep one writer per file. No implementations or global installation."
     [descriptors target]
     (when-not (sequential? descriptors)
       (throw (ex-info "expected a sequence of declarations" {:target target})))
     (locking #'publish!
       (let [file (.getAbsoluteFile (io/file target))
             previous (previous-publication file)
             assigned (mapv (partial published-entity previous) descriptors)
             local (entities->registry assigned)
             published (mapv (partial resolve-deps local) assigned)
             registry (entities->registry published)]
         (write-publication! file published)
         registry))))

(defn attach-impls
  "Attach implementations by ID or semantic key. Only execution functions need
  bindings. Reject unknown, non-function and duplicate targets in both modes."
  ([registry id->impl]
   (attach-impls registry id->impl true))
  ([registry id->impl require-complete?]
   (let [function-ids (get-in registry [:noema.registry/type->ids :noema.type/execution-function] #{})
         bindings (reduce-kv
                   (fn [m ref impl]
                     (let [id (resolve-id registry :noema.type/execution-function ref)]
                       (when (contains? m id)
                         (throw (ex-info "duplicate implementation" {:noema.entity/id id})))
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
                  (assoc-in r [:noema.registry/entities id :noema.entity/impl] impl))
                registry bindings))))

(defn merge-registries
  "Later IDs win. Independent registries may share keys, so use IDs for ambiguous lookups."
  [& regs]
  (let [groups (for [r regs]
                 (update-vals (:noema.registry/entities r) (partial resolve-deps r)))]
    (reduce #(index-entity %1 %2 true) empty-registry (vals (apply merge groups)))))

(defn install!
  [registry]
  (reset! *registry registry)
  registry)

(defn current [] @*registry)

(defn entity
  "Look up a UUID, semantic key or legacy function ID. Return nil if absent.
  Supply the type when multiple types share a key."
  ([id] (entity (current) id))
  ([registry id]
   (get-in registry [:noema.registry/entities (resolve-id registry id)]))
  ([registry type ref]
   (let [e (get-in registry [:noema.registry/entities (resolve-id registry type ref)])]
     (when (= type (:noema.entity/type e)) e))))

(defn of-type
  "Return the entities of a given type, or an empty vector."
  ([type] (of-type (current) type))
  ([registry type]
   (mapv (:noema.registry/entities registry)
         (get-in registry [:noema.registry/type->ids type]))))

(defn tagged
  ([tag] (tagged (current) tag))
  ([registry tag]
   (mapv (:noema.registry/entities registry)
         (get-in registry [:noema.registry/tag->ids tag]))))

#?(:clj
   (defn collect-source-vars
     "Collect annotated Vars for one set of declarations. Reject competing bindings."
     [ns-syms]
     (reduce
      (fn [bindings v]
        (if-let [ref (:noema.source/id (meta v))]
          (do
            (when (or (:macro (meta v)) (not (bound? v)) (not (fn? @v)))
              (throw (ex-info "expected an annotated public function"
                              {:noema.source/id ref :var (symbol v)})))
            (when (contains? bindings ref)
              (throw (ex-info "duplicate implementation" {:noema.source/id ref})))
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
