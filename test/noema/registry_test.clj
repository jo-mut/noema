(ns noema.registry-test
  (:require [clojure.spec.alpha :as s]
            [clojure.test :refer [deftest is testing]]
            [noema.registry :as reg]
            [noema.graph :as graph]
            [noema.query :as q]
            [noema.exec :as exec]
            [noema.integrant :as integrant]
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
                    ["demo/registry/fixtures.edn"]
                    ["demo/noema/demo_impl.clj"])
            greet (->> (:noema.check/entities report)
                       (filter #(= :fn.demo/greet (:noema.entity/id %)))
                       first)]
        (is (empty? (:noema.check/errors report)))
        (is (= 2 (count (:noema.check/entities report))))
        (is (= #{:fn.demo/format} (:noema.check/direct greet)))
        (is (= #{:fn.demo/format} (:noema.check/expanded greet)))
        (is (empty? (:noema.check/missing greet)))))))

(def read-id #uuid "236ef283-ab96-420e-920c-76cae907b640")

(def read-activity
  {:noema.entity/id read-id
   :noema.entity/key :activity/read
   :noema.entity/type :example/activity
   :noema.entity/tags #{:example/resources}
   :noema.entity/ref :contracts/read})

(def keep-activity
  {:noema.entity/id #uuid "674fb7f5-f2b4-40b5-a06b-5302bb5c49e1"
   :noema.entity/type :example/activity
   :noema.entity/tags #{:example/resources}})

(def legacy-function
  {:noema.entity/id :fn/read
   :noema.entity/type :noema.type/execution-function})

(deftest independent-registries
  (let [base (reg/entities->registry [read-activity])
        extended (reg/register base keep-activity)]
    (is (s/valid? :noema/registry extended))
    (is (= read-activity (reg/entity base read-id)))
    (is (= read-activity (reg/entity base (str read-id))))
    (is (= read-activity (reg/entity base :activity/read)))
    (is (nil? (reg/entity base (:noema.entity/id keep-activity))))
    (is (= [read-activity] (reg/of-type base :example/activity)))
    (is (= #{read-activity keep-activity}
           (set (reg/of-type extended :example/activity))
           (set (reg/tagged extended :example/resources))))
    (is (= [] (reg/of-type base :unknown/type)))
    (is (= [] (reg/tagged base :unknown/tag)))
    (is (nil? (reg/entity base :unknown/key)))))

(deftest installed-registry
  (let [previous (reg/current)]
    (try
      (reg/install! (reg/entities->registry [legacy-function read-activity]))
      (is (= read-activity (reg/entity :activity/read)))
      (is (= [read-activity] (reg/of-type :example/activity)))
      (is (= [legacy-function] (reg/of-type :noema.type/execution-function)))
      (reg/reset-registry!)
      (is (= (reg/entities->registry []) (reg/current)))
      (finally (reg/install! previous)))))

(deftest invalid-registration
  (doseq [bad [nil 42 (dissoc read-activity :noema.entity/id :noema.entity/key)
               (dissoc read-activity :noema.entity/type)
               (assoc read-activity :noema.entity/type "activity")
               (assoc read-activity :noema.entity/id :activity/read)
               (assoc read-activity :noema.entity/id "1-1-1-1-1")
               (assoc read-activity :noema.entity/key "read")]]
    (is (thrown? clojure.lang.ExceptionInfo (reg/entities->registry [bad]))))
  (testing "ID, semantic key and legacy ID conflicts in either order"
    (doseq [pair [[read-activity (assoc read-activity :noema.entity/id (str read-id))]
                  [read-activity (assoc keep-activity :noema.entity/key :activity/read)]
                  [legacy-function (assoc read-activity :noema.entity/key :fn/read)]
                  [legacy-function legacy-function]]
            entries [pair (reverse pair)]]
      (is (thrown? clojure.lang.ExceptionInfo (reg/entities->registry entries))))))

(deftest merge-reindexes-the-winning-descriptor
  (let [newer (assoc read-activity
                     :noema.entity/key :tool/read
                     :noema.entity/type :example/tool
                     :noema.entity/tags #{:tool})
        merged (reg/merge-registries (reg/entities->registry [read-activity])
                                     (reg/entities->registry [newer]))]
    (is (= newer (reg/entity merged read-id) (reg/entity merged :tool/read)))
    (is (= [newer] (reg/of-type merged :example/tool)))
    (is (= [newer] (reg/tagged merged :tool)))
    (is (nil? (reg/entity merged :activity/read)))
    (is (empty? (reg/of-type merged :example/activity)))
    (is (empty? (reg/tagged merged :example/resources)))
    (let [other (assoc keep-activity :noema.entity/key :tool/read :noema.entity/type :example/tool)
          both (reg/merge-registries merged (reg/entities->registry [other]))]
      (is (s/valid? :noema/registry both))
      (is (= newer (reg/entity both read-id)))
      (is (= other (reg/entity both (:noema.entity/id other))))
      (is (thrown? clojure.lang.ExceptionInfo (reg/entity both :example/tool :tool/read))))))

(deftest bindings-are-for-functions-only
  (let [f (assoc legacy-function
                 :noema.entity/id (str read-id)
                 :noema.entity/key :fn/read)
        registry (reg/entities->registry [f keep-activity])
        bound (reg/attach-impls registry {:fn/read identity})]
    (is (= {:ok 1} (exec/exec bound read-id {:ok 1})))
    (is (= {:ok 2} (exec/exec bound :fn/read {:ok 2})))
    (is (= [keep-activity] (reg/of-type bound :example/activity)))
    (is (thrown? clojure.lang.ExceptionInfo (reg/attach-impls registry {})))
    (is (thrown? clojure.lang.ExceptionInfo (reg/attach-impls registry {:fn/missing identity} false)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/attach-impls registry {(:noema.entity/id keep-activity) identity} false)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/attach-impls registry {read-id identity :fn/read identity})))))

(deftest semantic-keys-are-scoped-by-registry-and-type
  (let [activity (assoc read-activity :noema.entity/key :read)
        tool (assoc keep-activity :noema.entity/type :example/tool :noema.entity/key :read)
        a (reg/entities->registry [activity])
        b (reg/entities->registry [tool])]
    (is (= activity (reg/entity a :read)))
    (is (= tool (reg/entity b :read)))
    (is (nil? (reg/entity a :example/tool :read)))
    (doseq [r [(reg/merge-registries a b) (reg/entities->registry [tool activity])]]
      (is (s/valid? :noema/registry r))
      (is (= activity (reg/entity r :example/activity :read) (reg/entity r read-id)))
      (is (= tool (reg/entity r :example/tool :read)))
      (is (nil? (reg/entity r :example/tool read-id)))
      (is (nil? (reg/entity r :example/activity :missing)))
      (is (= {:error :ambiguous-key :key :read
              :candidates {:example/activity #{read-id}
                           :example/tool #{(:noema.entity/id tool)}}}
             (try (reg/entity r :read)
                  (catch clojure.lang.ExceptionInfo e (ex-data e)))))
      (is (thrown? clojure.lang.ExceptionInfo
                   (reg/register r (assoc activity :noema.entity/id (random-uuid))))))))

(deftest function-binding-and-execution-use-the-function-scope
  (let [activity (assoc read-activity :noema.entity/key :read)
        f (assoc keep-activity
                 :noema.entity/type :noema.type/execution-function
                 :noema.entity/key :read
                 :noema.entity/context [:db])
        registry (reg/entities->registry [activity f])
        bound (reg/attach-impls registry {:read identity})]
    (is (= {:ok 1} (exec/exec bound :read {:ok 1})))
    (is (= {:db 42} (integrant/with-system-keys bound {:db 42 :extra true} :read {})))
    (is (= activity (reg/entity bound :example/activity :read)))
    (is (thrown? clojure.lang.ExceptionInfo (reg/entity bound :read)))))
