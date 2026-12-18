(ns noema.graph
  "Build G=(V,E,λ) from a registry. Edges are map-shaped; indexes by label."
  (:require [noema.edge :as edge]
            [noema.registry :as reg]
            [noema.specs :as specs]
            [clojure.spec.alpha :as s]))

(defn- add-vertex [vertices vid attrs]
  (update vertices vid #(merge {:vertex-id vid} attrs %)))

(defn- add-edge [edges e]
  (let [k (edge/edge-key e)]
    (when-not (edge/valid-edge? e)
      (throw (ex-info "invalid edge" {:explain (edge/explain-edge e) :edge e})))
    (assoc edges k e)))

(defn- index-adj
  "Build out/in maps: vertex → label → #{neighbor-vertex-ids}."
  [edges]
  (reduce-kv
   (fn [[out in] _ {:keys [from to label]}]
     [(update-in out [from label] (fnil conj #{}) to)
      (update-in in [to label] (fnil conj #{}) from)])
   [{} {}]
   edges))

(defn build-graph
  "Reify entity :deps/:context/:response/:tags into a property multigraph."
  [registry]
  (let [functions (reg/of-type registry :execution-function)
        [vertices edges]
        (reduce
         (fn [[vs es] e]
           (let [id (:id e)
                 deps (mapv #(reg/resolve-id registry :execution-function %)
                            (:deps e))
                 fv (edge/fn-vertex id)
                 vs (add-vertex vs fv {:kind :fn
                                       :id id})
                 vs (reduce (fn [vs t]
                              (add-vertex vs (edge/tag-vertex t)
                                          {:kind :tag}))
                            vs
                            (:tags e))
                 vs (reduce (fn [vs k]
                              (add-vertex vs (edge/data-vertex k)
                                          {:kind :data}))
                            vs
                            (concat (:context e)
                                    (:response e)))
                 vs (reduce (fn [vs dep]
                              (add-vertex vs (edge/fn-vertex dep)
                                          {:kind :fn
                                           :id dep}))
                            vs
                            deps)
                 es (reduce (fn [es dep]
                              (add-edge es (edge/make-edge fv (edge/fn-vertex dep)
                                                           :depends-on)))
                            es
                            deps)
                 es (reduce (fn [es k]
                              (add-edge es (edge/make-edge fv (edge/data-vertex k)
                                                           :consumes)))
                            es
                            (:context e))
                 es (reduce (fn [es k]
                              (add-edge es (edge/make-edge fv (edge/data-vertex k)
                                                           :produces)))
                            es
                            (:response e))
                 es (reduce (fn [es t]
                              (add-edge es (edge/make-edge fv (edge/tag-vertex t)
                                                           :tagged)))
                            es
                            (:tags e))]
             [vs es]))
         [{} {}]
         functions)
        [out in] (index-adj edges)
        g {:vertices vertices
           :edges edges
           :out out
           :in in}]
    (when-not (s/valid? ::specs/graph g)
      (throw (ex-info "invalid graph" {:explain (specs/explain ::specs/graph g)})))
    g))

(defn project
  "Keep only edges whose label is in `labels` (set); rebuild adjacency."
  [g labels]
  (let [labels (set labels)
        edges (into {}
                    (filter (fn [[_ e]] (contains? labels (:label e))))
                    (:edges g))
        [out in] (index-adj edges)]
    (assoc g
           :edges edges
           :out out
           :in in)))
