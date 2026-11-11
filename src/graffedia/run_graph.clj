(ns graffedia.run-graph
  "Experimental: induce :depends-on DAG → topo → run many impls.
  Prefer named `graffedia.exec/exec` for normal calls."
  (:require [graffedia.edge :as edge]
            [graffedia.exec :as exec]
            [graffedia.topo :as topo]))

(defn run-graph
  "Walk topo order of fn vertices; call each impl with the accumulating arg map.
  Merges each result into the accum. Experimental."
  [registry g arg]
  (let [order (topo/topological-order g)]
    (reduce
     (fn [acc vid]
       (let [id (second vid)
             e (get-in registry [:graffedia.registry/entities id])]
         (if (and e (:graffedia.entity/impl e))
           (merge acc (exec/exec registry id acc))
           acc)))
     arg
     order)))
