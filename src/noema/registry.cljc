(ns noema.registry
  "Immutable entity registries indexed by ID, semantic key, type and tag."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            #?(:clj [clojure.java.io :as io])
            [noema.specs]))

(def ^:private empty-registry
  {:noema.registry/entities {}
   :noema.registry/key->id {}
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
  "Normalize UUID strings before registry and static validation."
  [entity]
  (if (and (map? entity) (contains? entity :noema.entity/id))
    (update entity :noema.entity/id canonical-id)
    entity))

(defn resolve-id
  "Resolve a semantic key to its ID, leaving unknown references available for diagnostics."
  [registry ref]
  (if (keyword? ref)
    (get-in registry [:noema.registry/key->id ref] ref)
    (canonical-id ref)))

(defn- validate-entity!
  [e]
  (when-not (s/valid? :noema/entity e)
    (throw (ex-info "invalid noema entity"
                    {:noema.check/explain (s/explain-data :noema/entity e)
                     :noema.entity/id (:noema.entity/id e)})))
  e)

(defn register
  "Return a new registry containing descriptor. IDs and semantic keys must
  be unambiguous, including legacy keyword function IDs."
  [registry descriptor]
  (let [{:noema.entity/keys [id key type tags] :as entity}
        (validate-entity! (normalize-entity descriptor))
        taken? #(or (contains? (:noema.registry/entities registry) %)
                    (contains? (:noema.registry/key->id registry) %))]
    (when (taken? id)
      (throw (ex-info "duplicate entity id" {:noema.entity/id id})))
    (when (and key (or (= key id) (taken? key)))
      (throw (ex-info "duplicate entity key" {:noema.entity/key key :noema.entity/id id})))
    (let [registry (-> registry
                       (assoc-in [:noema.registry/entities id] entity)
                       (update-in [:noema.registry/type->ids type] (fnil conj #{}) id))
          registry (if key (assoc-in registry [:noema.registry/key->id key] id) registry)]
      (reduce (fn [r tag]
                (update-in r [:noema.registry/tag->ids tag] (fnil conj #{}) id))
              registry tags))))

(defn entities->registry
  "Build an independent registry from descriptors without requiring implementations."
  [entity-seq]
  (reduce register empty-registry entity-seq))

(defn read-edn-entities
  "Read a classpath-or-file EDN resource that is a vector of entity maps."
  [path]
  (let [raw #?(:clj (slurp (or (io/resource path)
                               (io/file path)
                               (throw (ex-info "EDN not found" {:path path}))))
               :cljs (throw (ex-info "read-edn-entities is CLJ/bb only" {:path path})))
        data (edn/read-string raw)]
    (when-not (vector? data)
      (throw (ex-info "registry EDN must be a vector of entity maps" {:path path})))
    data))

(defn attach-impls
  "Attach implementations by ID or semantic key. Only execution functions need
  bindings. Reject unknown, non-function and duplicate targets in both modes."
  ([registry id->impl]
   (attach-impls registry id->impl true))
  ([registry id->impl require-complete?]
   (let [function-ids (get-in registry [:noema.registry/type->ids :noema.type/execution-function] #{})
         bindings (reduce-kv
                   (fn [m ref impl]
                     (let [id (resolve-id registry ref)]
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
  "Later IDs win. Rebuild indexes from the winners and reject ambiguous keys."
  [& regs]
  (entities->registry (vals (apply merge (map :noema.registry/entities regs)))))

(defn install!
  [registry]
  (reset! *registry registry)
  registry)

(defn current [] @*registry)

(defn entity
  "Look up a UUID, semantic key or legacy function ID. Return nil if absent."
  ([id] (entity (current) id))
  ([registry id]
   (get-in registry [:noema.registry/entities (resolve-id registry id)])))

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
   (defn- ns-source-vars
     "Return map of entity-id → Var for vars in `ns-sym` with :noema.source/id."
     [ns-sym]
     (require ns-sym)
     (let [ns-obj (find-ns ns-sym)]
       (into {}
             (keep (fn [^clojure.lang.Var v]
                     (when-let [id (:noema.source/id (meta v))]
                       [id v])))
             (vals (ns-publics ns-obj))))))

#?(:clj
   (defn collect-source-vars
     [ns-syms]
     (apply merge (map ns-source-vars ns-syms))))

#?(:clj
   (defn load!
     "Read EDN paths (classpath or file), collect :noema.source/id vars from
     namespaces, attach Vars as :noema.entity/impl, install global registry."
     [edn-paths ns-syms]
     (let [entities (mapcat read-edn-entities edn-paths)
           reg (entities->registry entities)
           id->var (collect-source-vars ns-syms)
           reg' (attach-impls reg id->var true)]
       (install! reg'))))
