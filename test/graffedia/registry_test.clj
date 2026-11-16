(ns graffedia.registry-test
  (:require [clojure.test :refer [deftest is testing]]
            [graffedia.registry :as reg]
            [graffedia.graph :as graph]
            [graffedia.query :as q]
            [graffedia.exec :as exec]
            [graffedia.rules :as rules]
            [graffedia.topo :as topo]
            [graffedia.check :as check]
            [graffedia.demo-impl]))

(deftest load-build-exec
  (reg/reset-registry!)
  (let [reg (reg/load! ["registry/fixtures.edn"] '[graffedia.demo-impl])
        g (graph/build-graph reg)]
    (testing "entity + tags"
      (is (= :fn.demo/greet (:graffedia.entity/id (reg/entity :fn.demo/greet))))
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
      (with-redefs [graffedia.demo-impl/format-greeting
                    (fn [_] {:demo/message "STUB"})]
        (is (= {:demo/message "STUB"}
               (exec/exec :fn.demo/greet {:demo/name "Ada"})))))
    (testing "inject by id"
      (is (= {:demo/message "INJECT"}
             (exec/exec :fn.demo/greet
                        {:demo/name "Ada"
                         :graffedia.exec/inject
                         {:fn.demo/format (fn [_] {:demo/message "INJECT"})}}))))
    (testing "topo order dependee before depender"
      (let [order (map second (topo/topological-order g))]
        (is (= [:fn.demo/format :fn.demo/greet] order))))
    (testing "rules select"
      (let [!ids (atom [])]
        (rules/apply-rules!
         reg
         [{:graffedia.rule/select {:graffedia.rule.select/all [:demo/hello]
                                   :graffedia.rule.select/none [:scope/internal]}
           :graffedia.rule/then (fn [e] (swap! !ids conj (:graffedia.entity/id e)))}])
        (is (= [:fn.demo/greet] @!ids))))
    (testing "static check edn + sources + dep expansion on entities"
      (let [report (check/check-paths
                    ["test/resources/registry/fixtures.edn"]
                    ["test/graffedia/demo_impl.clj"])
            greet (->> (:graffedia.check/entities report)
                       (filter #(= :fn.demo/greet (:graffedia.entity/id %)))
                       first)]
        (is (empty? (:graffedia.check/errors report)))
        (is (= 2 (count (:graffedia.check/entities report))))
        (is (= #{:fn.demo/format} (:graffedia.check/direct greet)))
        (is (= #{:fn.demo/format} (:graffedia.check/expanded greet)))
        (is (empty? (:graffedia.check/missing greet)))))))
