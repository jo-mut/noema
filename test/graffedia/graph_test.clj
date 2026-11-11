(ns graffedia.graph-test
  (:require [clojure.test :refer [deftest is]]
            [graffedia.registry :as reg]
            [graffedia.graph :as graph]
            [graffedia.query :as q]
            [graffedia.edge :as edge]))

(deftest blast-radius
  (let [reg (reg/entities->registry
             [{:graffedia.entity/id :fn/a
               :graffedia.entity/type :graffedia.type/execution-function
               :graffedia.entity/deps #{:fn/b}}
              {:graffedia.entity/id :fn/b
               :graffedia.entity/type :graffedia.type/execution-function
               :graffedia.entity/deps #{}}
              {:graffedia.entity/id :fn/c
               :graffedia.entity/type :graffedia.type/execution-function
               :graffedia.entity/deps #{:fn/b}}])
        g (graph/build-graph reg)]
    (is (= #{:fn/a :fn/c} (q/blast-radius g :fn/b)))
    (is (contains? (:graffedia.graph/edges g)
                   (edge/edge-key
                    (edge/make-edge (edge/fn-vertex :fn/a)
                                    (edge/fn-vertex :fn/b)
                                    :graffedia.edge.label/depends-on))))))
