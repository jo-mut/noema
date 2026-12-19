(ns noema.registry
  "Immutable entity registries indexed by ID, semantic key, type and tag."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            #?(:clj [clojure.java.io :as io])
            [noema.specs :as specs]
            [noema.version :as version]))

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
   :versions {}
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
    (when-not (case (get-in registry [:types (:type entity) :versioning])
                :version (:version entity)
                :revision (:revision entity)
                :none (not (or (:version entity) (:revision entity)))
                true)
      (throw (ex-info "entity does not follow its type's versioning" context)))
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

(defn descriptors
  "All declarations, including historical releases. Bound registries also contain Vars."
  [registry]
  (concat (remove :version (vals (:entities registry)))
          (mapcat vals (vals (:versions registry)))))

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
      (doseq [entity (descriptors registry) :when (= k (:type entity))]
        (validate-entity! updated entity))
      updated)))

(defn- previous-entity [registry id]
  (or (get-in registry [:entities id])
      (first (vals (get-in registry [:versions id])))))

(defn- assign-id [registry descriptor]
  (let [{:keys [type key version revision]} descriptor
        ids (get-in registry [:key->type->ids key type])]
    (if (and (map? descriptor) (not (contains? descriptor :id)) key
             (or version revision) (seq ids))
      (assoc descriptor :id (unique-id key {type ids}))
      (normalize-entity descriptor))))

(defn- index-current [registry {:keys [id type tags] :as entity}]
  (let [previous (get-in registry [:entities id])
        registry (reduce (fn [r tag]
                           (let [ids (disj (get-in r [:tag->ids tag]) id)]
                             (if (seq ids)
                               (assoc-in r [:tag->ids tag] ids)
                               (update r :tag->ids dissoc tag))))
                         registry (:tags previous))]
    (reduce (fn [r tag] (update-in r [:tag->ids tag] (fnil conj #{}) id))
            (-> registry
                (assoc-in [:entities id] entity)
                (update-in [:type->ids type] (fnil conj #{}) id))
            tags)))

(defn- same-release [old new]
  (when (or (not= (dissoc old :impl) (dissoc new :impl))
            (and (:impl old) (:impl new) (not= (:impl old) (:impl new))))
    (throw (ex-info "conflicting copies of an immutable release"
                    {:error :version-conflict :id (:id new) :version (:version new)})))
  (if (:impl old) old new))

(defn- index-entity
  [registry descriptor merging?]
  (let [{:keys [id key type version revision] :as entity}
        (validate-entity! registry (assign-id registry descriptor))
        previous (previous-entity registry id)
        ids (get-in registry [:key->type->ids key type])]
    (when (and previous
               (or (not= [type key] [(:type previous) (:key previous)])
                   (not= (some? version) (some? (:version previous)))
                   (not= (some? revision) (some? (:revision previous)))))
      (throw (ex-info "conflicting identity" {:error :identity-conflict :id id})))
    (when (and key (not merging?) (seq ids) (not (contains? ids id)))
      (throw (ex-info "duplicate entity key" {:error :duplicate-entity-keys :key key :type type :id id})))
    (let [r (if key (update-in registry [:key->type->ids key type] (fnil conj #{}) id) registry)]
      (cond
        version
        (let [old (get-in r [:versions id version])
              release (if old (same-release old entity) entity)
              r (assoc-in r [:versions id version] release)
              current (get-in r [:entities id :version])]
          (if (= version (version/select [current version] :latest))
            (index-current r release)
            r))

        (nil? previous) (index-current r entity)

        revision
        (cond
          (> revision (:revision previous)) (index-current r entity)
          (= entity previous) r
          (and merging? (< revision (:revision previous))) r
          :else (throw (ex-info "revision must advance"
                                {:error :revision-conflict :id id :revision revision})))

        :else (throw (ex-info "duplicate entity id" {:error :duplicate-entity-ids :id id}))))))

(defn register
  "Keys identify one UUID per type. Releases and revisions reuse that UUID.
  Use publish! to preserve generated identities across reloads."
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
   (defn- published-entity [previous local descriptor]
     (let [{:keys [key type]} descriptor
           id (first (get-in previous [:key->type->ids key type]))]
       (when (and (map? descriptor) (contains? descriptor :impl))
         (throw (ex-info "publish declarations before attaching implementations" {:key key})))
       (when (and id (contains? descriptor :id)
                  (not= id (canonical-id (:id descriptor))))
         (throw (ex-info "conflicting published ID" {:key key :type type :expected id})))
       (let [e (assign-id local (if id (assoc descriptor :id id) descriptor))
             old (previous-entity previous (:id e))]
         (when (and old (or (:revision old) (:revision e)))
           (register previous e))
         e))))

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
     "Write a snapshot to a separate EDN file, retaining immutable releases.
     Reuse IDs by type and key from this file on subsequent calls.
     An optional first registry provides only its trusted types. Keep one writer per file."
     ([descriptors target] (publish! empty-registry descriptors target))
     ([registry declarations target]
      (when-not (sequential? declarations)
        (throw (ex-info "expected a sequence of declarations" {:target target})))
      (locking #'publish!
        (let [file (.getAbsoluteFile (io/file target))
              previous (previous-publication file)
              [local assigned]
              (reduce (fn [[r entries] declaration]
                        (let [e (published-entity previous r declaration)]
                          [(register r e) (conj entries e)]))
                      [empty-registry []] declarations)
              base (assoc empty-registry :types (:types registry))
              ;; Releases are append-only. Live and unversioned data use the new snapshot.
              history (mapcat vals (vals (:versions previous)))
              retained (reduce register base history)
              published (mapv (comp (partial resolve-deps retained)
                                    (partial resolve-deps local)) assigned)
              result (reduce register retained published)
              entries (distinct (concat (remove #(and (:revision %)
                                                      (not= % (get-in result [:entities (:id %)])))
                                               published)
                                        history))]
          (write-publication! file (vec entries))
          result)))))

(defn- function-ref [{:keys [id version]}]
  (if version {:id id :version version} id))

(defn- functions [registry]
  (filter #(= :execution-function (:type %)) (descriptors registry)))

(defn- check-sources! [ref sources]
  (doseq [{:keys [version] :as source} sources]
    (when (and (contains? source :version) (not (version/valid? version)))
      (throw (ex-info "invalid implementation version"
                      {:error :invalid-version :id ref :version version}))))
  (when (and (next sources)
             (or (not-every? :version sources)
                 (not (apply distinct? (map (juxt :impl :version) sources)))))
    (throw (ex-info "duplicate implementation" {:error :duplicate-implementations :id ref}))))

(defn- match-source [entity sources]
  (let [{:keys [id version]} (:implementation entity)
        wanted (or version (:version entity))
        matches (filter #(and (or (nil? id) (= id (:impl %)))
                              (or (nil? wanted) (= wanted (:version %))))
                        sources)]
    (when-not (= 1 (count matches))
      (throw (ex-info "expected one matching implementation"
                      {:error (if (seq matches) :duplicate-implementations :entity-without-source)
                       :id (:id entity) :version wanted :impl id})))
    (first matches)))

(defn resolve-implementations
  "Match trusted source metadata against every function release. Shared by the
  static checker and runtime. An explicit implementation version is independent
  of the function's release. Otherwise versioned functions match by version."
  [registry sources]
  (let [by-id (group-by #(resolve-id registry :execution-function (:id %)) sources)
        declared (functions registry)
        orphan (set/difference (set (keys by-id)) (set (map :id declared)))]
    (doseq [[id group] by-id] (check-sources! id group))
    (when (seq orphan)
      (throw (ex-info "implementation has no declaration" {:error :source-without-entity :ids orphan})))
    (into {} (map (fn [e] [(function-ref e) (match-source e (by-id (:id e)))])) declared)))

(defn attach-impls
  "Bind host implementations by key or UUID. For versioned functions supply
  an exact reference, e.g. {:id uuid :version \"1.0.0\"}."
  ([registry bindings] (attach-impls registry bindings true))
  ([registry bindings require-complete?]
   (let [expected (set (map function-ref (functions registry)))
         resolved (reduce-kv
                   (fn [m ref impl]
                     (let [target (if (map? ref) (or (:id ref) (:key ref)) ref)
                           id (resolve-id registry :execution-function target)
                           k (if (map? ref) {:id id :version (:version ref)} id)]
                       (when (contains? m k)
                         (throw (ex-info "duplicate implementation" {:ref ref})))
                       (assoc m k impl)))
                   {} bindings)
         provided (set (keys resolved))
         missing (when require-complete? (set/difference expected provided))
         orphan (set/difference provided expected)]
     (when (seq missing)
       (throw (ex-info "entities missing impl" {:missing missing})))
     (when (seq orphan)
       (throw (ex-info "impls with no entity" {:orphan orphan})))
     (reduce-kv
      (fn [r ref impl]
        (if (map? ref)
          (let [{:keys [id version]} ref]
            (cond-> (assoc-in r [:versions id version :impl] impl)
              (= version (get-in r [:entities id :version]))
              (assoc-in [:entities id :impl] impl)))
          (assoc-in r [:entities ref :impl] impl)))
      registry resolved))))

(defn merge-registries
  "Combine immutable releases, latest revisions and last-wins unversioned entities.
  Shared type definitions must agree. Use IDs for ambiguous keys."
  [& regs]
  (let [types (apply merge-with
                     (fn [a b]
                       (if (= a b)
                         a
                         (throw (ex-info "conflicting type definitions"
                                         {:error :conflicting-type :type (:key a)}))))
                     (:types empty-registry) (map :types regs))
        entries (for [r regs, e (descriptors r)] (resolve-deps r e))
        by-id (group-by :id entries)
        winners (mapcat (fn [group]
                          (if (some #(or (:version %) (:revision %)) group)
                            group [(last group)]))
                        (vals by-id))]
    (reduce #(index-entity %1 %2 true)
            (assoc empty-registry :types types) winners)))

(defn install!
  [registry]
  (reset! *registry registry)
  registry)

(defn current [] @*registry)

(defn resolve-version
  "Resolve once. Keep the returned EDN map to invoke the exact release later."
  [registry type ref requested]
  (let [id (resolve-id registry type ref)
        releases (get-in registry [:versions id])
        selected (version/select (keys releases) requested)]
    (when-not (and selected (= type (:type (get releases selected))))
      (throw (ex-info "no matching release"
                      {:error :version-not-found :type type :ref ref :requested requested})))
    {:id id :type type :requested requested :version selected}))

(defn entity
  "Look up a UUID, semantic key or resolved version. Plain references select
  the latest stable release. Supply the type when multiple types share a key."
  ([ref] (entity (current) ref))
  ([registry ref] (entity registry nil ref))
  ([registry type ref]
   (let [target (if (map? ref) (or (:id ref) (:key ref)) ref)
         scope (or type (:type ref))
         id (if scope (resolve-id registry scope target) (resolve-id registry target))
         e (if (map? ref)
             (get-in registry [:versions id (:version ref)])
             (get-in registry [:entities id]))]
     (when (and (or (nil? type) (= type (:type e)))
                (or (nil? (:type ref)) (= (:type ref) (:type e))))
       e))))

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
     "Collect trusted Vars. Distinct implementation versions may share a local key."
     [ns-syms]
     (let [vars (for [ns-sym (distinct ns-syms)
                      :let [_ (require ns-sym)]
                      v (vals (ns-publics ns-sym))
                      :when (:id (meta v))]
                  v)]
       (into {}
             (for [[ref group] (group-by (comp :id meta) vars)
                   :let [_ (check-sources! ref (map meta group))]
                   v group]
               (do
                 (when (or (:macro (meta v)) (not (bound? v)) (not (fn? @v)))
                   (throw (ex-info "expected an annotated public function" {:id ref :var (symbol v)})))
                 [(if (next group) (select-keys (meta v) [:id :impl :version]) ref) v]))))))

#?(:clj
   (defn bind-sources
     "Bind all function releases to trusted public Vars, without installing globally."
     [registry ns-syms]
     (let [vars (vals (collect-source-vars ns-syms))
           sources (map #(assoc (select-keys (meta %) [:id :version :impl]) :var %) vars)]
       (attach-impls registry (update-vals (resolve-implementations registry sources) :var)))))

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
