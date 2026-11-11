(ns graffedia.topo
  "DAG check + topological order on a projected :depends-on subgraph."
  (:require [graffedia.graph :as graph]
            [graffedia.query :as q]))

(defn depends-on-graph
  [g]
  (graph/project g #{:graffedia.edge.label/depends-on}))

(defn- fn-vertices
  [g]
  (into #{}
        (filter #(= :graffedia.vertex.kind/fn (first %)))
        (keys (:graffedia.graph/vertices g))))

(defn topological-order
  "Kahn topo-sort of fn vertices on :depends-on (dependee before depender).
  Throws if a cycle exists.

  Edge A -depends-on-> B means A needs B, so B is ordered before A."
  [g]
  (let [g (depends-on-graph g)
        verts (fn-vertices g)
        label :graffedia.edge.label/depends-on
        ;; indegree = number of deps still outstanding (= outbound depends-on count)
        indeg (reduce
               (fn [m v]
                 (assoc m v (count (q/neighbors-out g v label))))
               {}
               verts)
        ready (into [] (filter #(zero? (get indeg % 0)) verts))]
    (loop [q ready
           indeg indeg
           order []
           seen #{}]
      (if (empty? q)
        (if (= (count order) (count verts))
          order
          (throw (ex-info "cycle in :depends-on graph"
                          {:ordered order
                           :remaining (into #{} (remove seen) verts)})))
        (let [v (peek q)
              q (pop q)]
          (if (contains? seen v)
            (recur q indeg order seen)
            (let [dependents (q/neighbors-in g v label)
                  indeg (reduce (fn [m d] (update m d dec)) indeg dependents)
                  newly (filterv #(zero? (get indeg % 0)) dependents)]
              (recur (into newly q) indeg (conj order v) (conj seen v)))))))))

(defn assert-dag!
  [g]
  (topological-order g)
  g)
