(ns noema.graph
  "Build G=(V,E,λ) from a registry. Edges are map-shaped; indexes by label."
  (:require [noema.edge :as edge]
            [noema.registry :as reg]
            [noema.specs]
            [clojure.spec.alpha :as s]))

(defn- add-vertex [vertices vid attrs]
  (update vertices vid #(merge {:noema.vertex/id vid} attrs %)))

(defn- add-edge [edges e]
  (let [k (edge/edge-key e)]
    (when-not (edge/valid-edge? e)
      (throw (ex-info "invalid edge" {:explain (edge/explain-edge e) :edge e})))
    (assoc edges k e)))

(defn- index-adj
  "Build out/in maps: vertex → label → #{neighbor-vertex-ids}."
  [edges]
  (reduce-kv
   (fn [[out in] _ {:noema.edge/keys [from to label]}]
     [(update-in out [from label] (fnil conj #{}) to)
      (update-in in [to label] (fnil conj #{}) from)])
   [{} {}]
   edges))

(defn build-graph
  "Reify entity :deps/:context/:response/:tags into a property multigraph."
  [registry]
  (let [functions (reg/of-type registry :noema.type/execution-function)
        [vertices edges]
        (reduce
         (fn [[vs es] e]
           (let [id (:noema.entity/id e)
                 deps (mapv #(reg/resolve-id registry :noema.type/execution-function %)
                            (:noema.entity/deps e))
                 fv (edge/fn-vertex id)
                 vs (add-vertex vs fv {:noema.vertex/kind :noema.vertex.kind/fn
                                       :noema.entity/id id})
                 vs (reduce (fn [vs t]
                              (add-vertex vs (edge/tag-vertex t)
                                          {:noema.vertex/kind :noema.vertex.kind/tag}))
                            vs
                            (:noema.entity/tags e))
                 vs (reduce (fn [vs k]
                              (add-vertex vs (edge/data-vertex k)
                                          {:noema.vertex/kind :noema.vertex.kind/data}))
                            vs
                            (concat (:noema.entity/context e)
                                    (:noema.entity/response e)))
                 vs (reduce (fn [vs dep]
                              (add-vertex vs (edge/fn-vertex dep)
                                          {:noema.vertex/kind :noema.vertex.kind/fn
                                           :noema.entity/id dep}))
                            vs
                            deps)
                 es (reduce (fn [es dep]
                              (add-edge es (edge/make-edge fv (edge/fn-vertex dep)
                                                           :noema.edge.label/depends-on)))
                            es
                            deps)
                 es (reduce (fn [es k]
                              (add-edge es (edge/make-edge fv (edge/data-vertex k)
                                                           :noema.edge.label/consumes)))
                            es
                            (:noema.entity/context e))
                 es (reduce (fn [es k]
                              (add-edge es (edge/make-edge fv (edge/data-vertex k)
                                                           :noema.edge.label/produces)))
                            es
                            (:noema.entity/response e))
                 es (reduce (fn [es t]
                              (add-edge es (edge/make-edge fv (edge/tag-vertex t)
                                                           :noema.edge.label/tagged)))
                            es
                            (:noema.entity/tags e))]
             [vs es]))
         [{} {}]
         functions)
        [out in] (index-adj edges)
        g {:noema.graph/vertices vertices
           :noema.graph/edges edges
           :noema.graph/out out
           :noema.graph/in in}]
    (when-not (s/valid? :noema/graph g)
      (throw (ex-info "invalid graph" {:explain (s/explain-data :noema/graph g)})))
    g))

(defn project
  "Keep only edges whose label is in `labels` (set); rebuild adjacency."
  [g labels]
  (let [labels (set labels)
        edges (into {}
                    (filter (fn [[_ e]] (contains? labels (:noema.edge/label e))))
                    (:noema.graph/edges g))
        [out in] (index-adj edges)]
    (assoc g
           :noema.graph/edges edges
           :noema.graph/out out
           :noema.graph/in in)))
