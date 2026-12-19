(ns noema.registry-test
  (:require [clojure.spec.alpha :as s]
            [noema.specs :as specs]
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
        g (graph/build-graph reg)
        greet-id (reg/resolve-id reg :greet)
        format-id (reg/resolve-id reg :format)]
    (testing "entity + tags"
      (is (uuid? greet-id))
      (is (= :greet (:name (reg/entity greet-id))))
      (is (= 2 (count (reg/tagged :hello)))))
    (testing "graph producers/consumers"
      (is (= #{greet-id format-id}
             (q/consumers-of g :name)))
      (is (= #{greet-id format-id}
             (q/producers-of g :message))))
    (testing "exec through Vars"
      (is (= {:message "hello, Ada"}
             (exec/exec :greet {:name "Ada"}))))
    (testing "with-redefs hits Var"
      (with-redefs [noema.demo-impl/format-greeting
                    (fn [_] {:message "STUB"})]
        (is (= {:message "STUB"}
               (exec/exec :greet {:name "Ada"})))))
    (testing "inject by id"
      (is (= {:message "INJECT"}
             (exec/exec :greet
                        {:name "Ada"
                         :inject
                         {:format (fn [_] {:message "INJECT"})}}))))
    (testing "topo order dependee before depender"
      (let [order (map second (topo/topological-order g))]
        (is (= [format-id greet-id] order))))
    (testing "rules select"
      (let [!ids (atom [])]
        (rules/apply-rules!
         reg
         [{:select {:all [:hello]
                   :none [:internal]}
           :then (fn [e] (swap! !ids conj (:id e)))}])
        (is (= [greet-id] @!ids))))
    (testing "static check edn + sources + dep expansion on entities"
      (let [report (check/check-paths
                    ["demo/registry/fixtures.edn"]
                    ["demo/noema/demo_impl.clj"])
            by-name (group-by :name (:entities report))
            greet (first (:greet by-name))
            expected #{(:id (first (:format by-name)))}]
        (is (empty? (:errors report)))
        (is (= 2 (count (:entities report))))
        (is (= expected (:direct greet)))
        (is (= expected (:expanded greet)))
        (is (empty? (:missing greet)))))))

(def read-id #uuid "236ef283-ab96-420e-920c-76cae907b640")

(def read-activity
  {:id read-id
   :name :read
   :type :activity
   :tags #{:resources}
   :ref :read-contract})

(def keep-activity
  {:id #uuid "674fb7f5-f2b4-40b5-a06b-5302bb5c49e1"
   :type :activity
   :tags #{:resources}})

(def read-function
  {:id (random-uuid)
   :name :read
   :type :execution-function})

(deftest independent-registries
  (let [base (reg/entities->registry [read-activity])
        extended (reg/register base keep-activity)]
    (is (s/valid? ::specs/registry extended))
    (is (= read-activity (reg/entity base read-id)))
    (is (= read-activity (reg/entity base (str read-id))))
    (is (= read-activity (reg/entity base :read)))
    (is (nil? (reg/entity base (:id keep-activity))))
    (is (= [read-activity] (reg/of-type base :activity)))
    (is (= #{read-activity keep-activity}
           (set (reg/of-type extended :activity))
           (set (reg/tagged extended :resources))))
    (is (= [] (reg/of-type base :unknown)))
    (is (= [] (reg/tagged base :unknown)))
    (is (nil? (reg/entity base :unknown)))))

(deftest installed-registry
  (let [previous (reg/current)]
    (try
      (reg/install! (reg/entities->registry [read-function read-activity]))
      (is (= read-activity (reg/entity (reg/current) :activity :read)))
      (is (= [read-activity] (reg/of-type :activity)))
      (is (= [read-function] (reg/of-type :execution-function)))
      (reg/reset-registry!)
      (is (= (reg/entities->registry []) (reg/current)))
      (finally (reg/install! previous)))))

(deftest invalid-registration
  (doseq [bad [nil 42 (dissoc read-activity :id :name)
               (dissoc read-activity :type)
               (assoc read-activity :type "activity")
               (assoc read-activity :id :read)
               (assoc read-activity :id "1-1-1-1-1")
               (assoc read-activity :name "read")
               (assoc read-function :id :read)
               (assoc read-function (keyword "entity" "docs") "Old field")
               (assoc read-activity :name (keyword "activity" "read"))]]
    (is (thrown? clojure.lang.ExceptionInfo (reg/entities->registry [bad]))))
  (testing "ID and local name conflicts in either order"
    (doseq [pair [[read-activity (assoc read-activity :id (str read-id))]
                  [read-activity (assoc keep-activity :name :read)]
                  [read-function read-function]]
            entries [pair (reverse pair)]]
      (is (thrown? clojure.lang.ExceptionInfo (reg/entities->registry entries))))))

(deftest merge-reindexes-the-winning-descriptor
  (let [newer (assoc read-activity
                     :name :fetch
                     :type :tool
                     :tags #{:tool})
        merged (reg/merge-registries (reg/entities->registry [read-activity])
                                     (reg/entities->registry [newer]))]
    (is (= newer (reg/entity merged read-id) (reg/entity merged :fetch)))
    (is (= [newer] (reg/of-type merged :tool)))
    (is (= [newer] (reg/tagged merged :tool)))
    (is (nil? (reg/entity merged :read)))
    (is (empty? (reg/of-type merged :activity)))
    (is (empty? (reg/tagged merged :resources)))
    (let [other (assoc keep-activity :name :fetch :type :tool)
          both (reg/merge-registries merged (reg/entities->registry [other]))]
      (is (s/valid? ::specs/registry both))
      (is (= newer (reg/entity both read-id)))
      (is (= other (reg/entity both (:id other))))
      (is (thrown? clojure.lang.ExceptionInfo (reg/entity both :tool :fetch))))))

(deftest bindings-are-for-functions-only
  (let [f (assoc read-function
                 :id (str read-id)
                 :name :read)
        registry (reg/entities->registry [f keep-activity])
        bound (reg/attach-impls registry {:read identity})]
    (is (= {:ok 1} (exec/exec bound read-id {:ok 1})))
    (is (= {:ok 2} (exec/exec bound :read {:ok 2})))
    (is (= [keep-activity] (reg/of-type bound :activity)))
    (is (thrown? clojure.lang.ExceptionInfo (reg/attach-impls registry {})))
    (is (thrown? clojure.lang.ExceptionInfo (reg/attach-impls registry {:missing identity} false)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/attach-impls registry {(:id keep-activity) identity} false)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/attach-impls registry {read-id identity :read identity})))))

(deftest names-are-scoped-by-registry-and-type
  (let [activity read-activity
        tool (assoc keep-activity :type :tool :name :read)
        a (reg/entities->registry [activity])
        b (reg/entities->registry [tool])]
    (is (= activity (reg/entity a :read)))
    (is (= tool (reg/entity b :read)))
    (is (nil? (reg/entity a :tool :read)))
    (doseq [r [(reg/merge-registries a b) (reg/entities->registry [tool activity])]]
      (is (s/valid? ::specs/registry r))
      (is (= activity (reg/entity r :activity :read) (reg/entity r read-id)))
      (is (= tool (reg/entity r :tool :read)))
      (is (nil? (reg/entity r :tool read-id)))
      (is (nil? (reg/entity r :activity :missing)))
      (is (= {:error :ambiguous-name :name :read
              :candidates {:activity #{read-id}
                           :tool #{(:id tool)}}}
             (try (reg/entity r :read)
                  (catch clojure.lang.ExceptionInfo e (ex-data e)))))
      (is (thrown? clojure.lang.ExceptionInfo
                   (reg/register r (assoc activity :id (random-uuid))))))))

(deftest function-binding-and-execution-use-the-function-scope
  (let [activity read-activity
        f (assoc keep-activity
                 :type :execution-function
                 :name :read
                 :context [:db])
        registry (reg/entities->registry [activity f])
        bound (reg/attach-impls registry {:read identity})]
    (is (= {:ok 1} (exec/exec bound :read {:ok 1})))
    (is (= {:db 42} (integrant/with-system-keys bound {:db 42 :extra true} :read {})))
    (is (= activity (reg/entity bound :activity :read)))
    (is (thrown? clojure.lang.ExceptionInfo (reg/entity bound :read)))))
