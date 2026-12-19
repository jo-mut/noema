(ns noema.graph-test
  (:require [clojure.test :refer [deftest is]]
            [noema.registry :as reg]
            [noema.graph :as graph]
            [noema.query :as q]
            [noema.edge :as edge]))

(deftest blast-radius
  (let [reg (reg/entities->registry
             [{:name :a
               :type :execution-function
               :deps #{:b}}
              {:name :b
               :type :execution-function
               :deps #{}}
              {:name :c
               :type :execution-function
               :deps #{:b}}])
        g (graph/build-graph reg)
        [a b c] (mapv #(reg/resolve-id reg %) [:a :b :c])]
    (is (= {:kind :fn :id a :vertex-id [:fn a]} (get-in g [:vertices [:fn a]])))
    (is (= #{a c} (q/blast-radius g b)))
    (is (contains? (:edges g)
                   (edge/edge-key
                    (edge/make-edge (edge/fn-vertex a)
                                    (edge/fn-vertex b)
                                    :depends-on))))))
