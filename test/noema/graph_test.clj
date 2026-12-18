(ns noema.graph-test
  (:require [clojure.test :refer [deftest is]]
            [noema.registry :as reg]
            [noema.graph :as graph]
            [noema.query :as q]
            [noema.edge :as edge]))

(deftest blast-radius
  (let [reg (reg/entities->registry
             [{:noema.entity/id :fn/a
               :noema.entity/type :noema.type/execution-function
               :noema.entity/deps #{:fn/b}}
              {:noema.entity/id :fn/b
               :noema.entity/type :noema.type/execution-function
               :noema.entity/deps #{}}
              {:noema.entity/id :fn/c
               :noema.entity/type :noema.type/execution-function
               :noema.entity/deps #{:fn/b}}])
        g (graph/build-graph reg)]
    (is (= #{:fn/a :fn/c} (q/blast-radius g :fn/b)))
    (is (contains? (:noema.graph/edges g)
                   (edge/edge-key
                    (edge/make-edge (edge/fn-vertex :fn/a)
                                    (edge/fn-vertex :fn/b)
                                    :noema.edge.label/depends-on))))))
