(ns noema.registry-test
  (:require [clojure.test :refer [deftest is testing]]
            [noema.registry :as reg]
            [noema.graph :as graph]
            [noema.query :as q]
            [noema.exec :as exec]
            [noema.rules :as rules]
            [noema.topo :as topo]
            [noema.check :as check]
            [noema.demo-impl]))

(deftest load-build-exec
  (reg/reset-registry!)
  (let [reg (reg/load! ["registry/fixtures.edn"] '[noema.demo-impl])
        g (graph/build-graph reg)]
    (testing "entity + tags"
      (is (= :fn.demo/greet (:noema.entity/id (reg/entity :fn.demo/greet))))
      (is (= 2 (count (reg/tagged :demo/hello)))))
    (testing "graph producers/consumers"
      (is (= #{:fn.demo/greet :fn.demo/format}
             (q/consumers-of g :demo/name)))
      (is (= #{:fn.demo/greet :fn.demo/format}
             (q/producers-of g :demo/message))))
    (testing "exec through Vars"
      (is (= {:demo/message "hello, Ada"}
             (exec/exec :fn.demo/greet {:demo/name "Ada"}))))
    (testing "with-redefs hits Var"
      (with-redefs [noema.demo-impl/format-greeting
                    (fn [_] {:demo/message "STUB"})]
        (is (= {:demo/message "STUB"}
               (exec/exec :fn.demo/greet {:demo/name "Ada"})))))
    (testing "inject by id"
      (is (= {:demo/message "INJECT"}
             (exec/exec :fn.demo/greet
                        {:demo/name "Ada"
                         :noema.exec/inject
                         {:fn.demo/format (fn [_] {:demo/message "INJECT"})}}))))
    (testing "topo order dependee before depender"
      (let [order (map second (topo/topological-order g))]
        (is (= [:fn.demo/format :fn.demo/greet] order))))
    (testing "rules select"
      (let [!ids (atom [])]
        (rules/apply-rules!
         reg
         [{:noema.rule/select {:noema.rule.select/all [:demo/hello]
                                   :noema.rule.select/none [:scope/internal]}
           :noema.rule/then (fn [e] (swap! !ids conj (:noema.entity/id e)))}])
        (is (= [:fn.demo/greet] @!ids))))
    (testing "static check edn + sources + dep expansion on entities"
      (let [report (check/check-paths
                    ["test/resources/registry/fixtures.edn"]
                    ["test/noema/demo_impl.clj"])
            greet (->> (:noema.check/entities report)
                       (filter #(= :fn.demo/greet (:noema.entity/id %)))
                       first)]
        (is (empty? (:noema.check/errors report)))
        (is (= 2 (count (:noema.check/entities report))))
        (is (= #{:fn.demo/format} (:noema.check/direct greet)))
        (is (= #{:fn.demo/format} (:noema.check/expanded greet)))
        (is (empty? (:noema.check/missing greet)))))))
