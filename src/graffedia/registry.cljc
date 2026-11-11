(ns graffedia.registry
  "Entity maps + tag index. Portable load merge; Var attach is host-supplied."
  (:require [clojure.edn :as edn]
            [clojure.set :as set]
            [clojure.spec.alpha :as s]
            #?(:clj [clojure.java.io :as io])
            [graffedia.specs]))

(defonce ^:private *registry
  (atom {:graffedia.registry/entities {}
         :graffedia.registry/tag->ids {}}))

(defn reset-registry!
  "Test helper — clear the global registry."
  []
  (reset! *registry {:graffedia.registry/entities {}
                     :graffedia.registry/tag->ids {}}))

(defn- index-tags
  [entities]
  (reduce-kv
   (fn [acc id e]
     (reduce (fn [a t] (update a t (fnil conj #{}) id))
             acc
             (:graffedia.entity/tags e)))
   {}
   entities))

(defn- validate-entity!
  [e]
  (when-not (s/valid? :graffedia/entity e)
    (throw (ex-info "invalid graffedia entity"
                    {:graffedia.check/explain (s/explain-data :graffedia/entity e)
                     :graffedia.entity/id (:graffedia.entity/id e)})))
  e)

(defn entities->registry
  "Build a registry map from a sequence of entity maps (no impl required)."
  [entity-seq]
  (let [entities (into {}
                       (map (fn [e]
                              (let [e (validate-entity! e)
                                    id (:graffedia.entity/id e)]
                                [id e])))
                       entity-seq)]
    {:graffedia.registry/entities entities
     :graffedia.registry/tag->ids (index-tags entities)}))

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
  "Merge id→Var (or any impl) onto entities. Asserts 1:1 coverage of provided map
  against entities that should have impls when `require-complete?` is true."
  ([registry id->impl]
   (attach-impls registry id->impl true))
  ([registry id->impl require-complete?]
   (let [entities (:graffedia.registry/entities registry)
         entity-ids (set (keys entities))
         impl-ids (set (keys id->impl))
         missing-impl (when require-complete? (set/difference entity-ids impl-ids))
         orphan-impl (set/difference impl-ids entity-ids)]
     (when (seq missing-impl)
       (throw (ex-info "entities missing impl" {:missing missing-impl})))
     (when (seq orphan-impl)
       (throw (ex-info "impls with no entity" {:orphan orphan-impl})))
     (let [entities' (reduce-kv
                      (fn [m id impl]
                        (update m id assoc :graffedia.entity/impl impl))
                      entities
                      id->impl)]
       (assoc registry
              :graffedia.registry/entities entities'
              :graffedia.registry/tag->ids (index-tags entities'))))))

(defn merge-registries
  "Disjoint-ish union: later entity id wins; tag indexes rebuilt."
  [& regs]
  (let [entities (apply merge (map :graffedia.registry/entities regs))]
    {:graffedia.registry/entities entities
     :graffedia.registry/tag->ids (index-tags entities)}))

(defn install!
  [registry]
  (reset! *registry registry)
  registry)

(defn current [] @*registry)

(defn entity
  ([id] (entity (current) id))
  ([registry id]
   (get-in registry [:graffedia.registry/entities id])))

(defn tagged
  ([tag] (tagged (current) tag))
  ([registry tag]
   (let [ids (get-in registry [:graffedia.registry/tag->ids tag] #{})]
     (mapv #(entity registry %) ids))))

#?(:clj
   (defn- ns-source-vars
     "Return map of entity-id → Var for vars in `ns-sym` with :graffedia.source/id."
     [ns-sym]
     (require ns-sym)
     (let [ns-obj (find-ns ns-sym)]
       (into {}
             (keep (fn [^clojure.lang.Var v]
                     (when-let [id (:graffedia.source/id (meta v))]
                       [id v])))
             (vals (ns-publics ns-obj))))))

#?(:clj
   (defn collect-source-vars
     [ns-syms]
     (apply merge (map ns-source-vars ns-syms))))

#?(:clj
   (defn load!
     "Read EDN paths (classpath or file), collect :graffedia.source/id vars from
     namespaces, attach Vars as :graffedia.entity/impl, install global registry."
     [edn-paths ns-syms]
     (let [entities (mapcat read-edn-entities edn-paths)
           reg (entities->registry entities)
           id->var (collect-source-vars ns-syms)
           reg' (attach-impls reg id->var true)]
       (install! reg'))))
