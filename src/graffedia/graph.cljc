(ns graffedia.graph
  "Build G=(V,E,λ) from a registry. Edges are map-shaped; indexes by label."
  (:require [graffedia.edge :as edge]
            [graffedia.specs]
            [clojure.spec.alpha :as s]))

(defn- add-vertex [vertices vid attrs]
  (update vertices vid #(merge {:graffedia.vertex/id vid} attrs %)))

(defn- add-edge [edges e]
  (let [k (edge/edge-key e)]
    (when-not (edge/valid-edge? e)
      (throw (ex-info "invalid edge" {:explain (edge/explain-edge e) :edge e})))
    (assoc edges k e)))

(defn- index-adj
  "Build out/in maps: vertex → label → #{neighbor-vertex-ids}."
  [edges]
  (reduce-kv
   (fn [[out in] _ {:graffedia.edge/keys [from to label]}]
     [(update-in out [from label] (fnil conj #{}) to)
      (update-in in [to label] (fnil conj #{}) from)])
   [{} {}]
   edges))

(defn build-graph
  "Reify entity :deps/:context/:response/:tags into a property multigraph."
  [registry]
  (let [entities (:graffedia.registry/entities registry)
        [vertices edges]
        (reduce-kv
         (fn [[vs es] id e]
           (let [fv (edge/fn-vertex id)
                 vs (add-vertex vs fv {:graffedia.vertex/kind :graffedia.vertex.kind/fn
                                       :graffedia.entity/id id})
                 vs (reduce (fn [vs t]
                              (add-vertex vs (edge/tag-vertex t)
                                          {:graffedia.vertex/kind :graffedia.vertex.kind/tag}))
                            vs
                            (:graffedia.entity/tags e))
                 vs (reduce (fn [vs k]
                              (add-vertex vs (edge/data-vertex k)
                                          {:graffedia.vertex/kind :graffedia.vertex.kind/data}))
                            vs
                            (concat (:graffedia.entity/context e)
                                    (:graffedia.entity/response e)))
                 vs (reduce (fn [vs dep]
                              (add-vertex vs (edge/fn-vertex dep)
                                          {:graffedia.vertex/kind :graffedia.vertex.kind/fn
                                           :graffedia.entity/id dep}))
                            vs
                            (:graffedia.entity/deps e))
                 es (reduce (fn [es dep]
                              (add-edge es (edge/make-edge fv (edge/fn-vertex dep)
                                                           :graffedia.edge.label/depends-on)))
                            es
                            (:graffedia.entity/deps e))
                 es (reduce (fn [es k]
                              (add-edge es (edge/make-edge fv (edge/data-vertex k)
                                                           :graffedia.edge.label/consumes)))
                            es
                            (:graffedia.entity/context e))
                 es (reduce (fn [es k]
                              (add-edge es (edge/make-edge fv (edge/data-vertex k)
                                                           :graffedia.edge.label/produces)))
                            es
                            (:graffedia.entity/response e))
                 es (reduce (fn [es t]
                              (add-edge es (edge/make-edge fv (edge/tag-vertex t)
                                                           :graffedia.edge.label/tagged)))
                            es
                            (:graffedia.entity/tags e))]
             [vs es]))
         [{} {}]
         entities)
        [out in] (index-adj edges)
        g {:graffedia.graph/vertices vertices
           :graffedia.graph/edges edges
           :graffedia.graph/out out
           :graffedia.graph/in in}]
    (when-not (s/valid? :graffedia/graph g)
      (throw (ex-info "invalid graph" {:explain (s/explain-data :graffedia/graph g)})))
    g))

(defn project
  "Keep only edges whose label is in `labels` (set); rebuild adjacency."
  [g labels]
  (let [labels (set labels)
        edges (into {}
                    (filter (fn [[_ e]] (contains? labels (:graffedia.edge/label e))))
                    (:graffedia.graph/edges g))
        [out in] (index-adj edges)]
    (assoc g
           :graffedia.graph/edges edges
           :graffedia.graph/out out
           :graffedia.graph/in in)))
