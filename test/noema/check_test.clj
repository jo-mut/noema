(ns noema.check-test
  (:require [clojure.test :refer [deftest is testing]]
            [noema.check :as check]))

(deftest expand-deps-transitive
  (let [id->deps {:a #{:b}
                  :b #{:c}
                  :c #{}}]
    (is (= {:direct #{:b}
            :expanded #{:b :c}
            :missing #{}}
           (check/expand-deps id->deps :a)))))

(deftest expand-deps-missing
  (let [id->deps {:a #{:ghost}}
        exp (check/expand-deps id->deps :a)]
    (is (= #{:ghost} (:direct exp)))
    (is (= #{:ghost} (:expanded exp)))
    (is (= #{:ghost} (:missing exp)))))

(deftest check-paths-reports-missing-deps
  (let [f (java.io.File/createTempFile "noema-check" ".edn")
        path (.getAbsolutePath f)
        only-id (random-uuid)]
    (spit f (pr-str [{:id only-id
                      :type :execution-function
                      :deps #{:missing}}]))
    (try
      (let [report (check/check-paths [path] [])]
        (is (some #(= :missing-deps (:error %))
                  (:errors report)))
        (is (= #{:missing}
               (get-in report [:dep-expansion only-id
                               :missing]))))
      (finally
        (.delete f)))))

(deftest mixed-registry-source-check
  (let [f (java.io.File/createTempFile "noema-check" ".edn")
        path (.getAbsolutePath f)
        id (random-uuid)
        format-id (random-uuid)
        entities [{:id (random-uuid)
                   :name :greet
                   :type :activity}
                  {:id (str id)
                   :name :greet
                   :type :execution-function}
                  {:id format-id
                   :name :format
                   :type :execution-function
                   :deps #{:greet}}]]
    (try
      (spit f (pr-str entities))
      (let [report (check/check-paths [path] ["demo/noema/demo_impl.clj"])]
        (is (empty? (:errors report)))
        (is (= #{id} (get-in report [:dep-expansion format-id
                                     :direct]))))
      (spit f (pr-str (assoc-in entities [0 :type] :execution-function)))
      (is (= [{:error :duplicate-entity-names :names #{:greet}}]
             (:errors (check/check-paths [path] []))))
      (finally (.delete f)))))
