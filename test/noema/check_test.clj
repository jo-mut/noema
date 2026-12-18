(ns noema.check-test
  (:require [clojure.test :refer [deftest is testing]]
            [noema.check :as check]))

(deftest expand-deps-transitive
  (let [id->deps {:fn/a #{:fn/b}
                  :fn/b #{:fn/c}
                  :fn/c #{}}]
    (is (= {:noema.check/direct #{:fn/b}
            :noema.check/expanded #{:fn/b :fn/c}
            :noema.check/missing #{}}
           (check/expand-deps id->deps :fn/a)))))

(deftest expand-deps-missing
  (let [id->deps {:fn/a #{:fn/ghost}}
        exp (check/expand-deps id->deps :fn/a)]
    (is (= #{:fn/ghost} (:noema.check/direct exp)))
    (is (= #{:fn/ghost} (:noema.check/expanded exp)))
    (is (= #{:fn/ghost} (:noema.check/missing exp)))))

(deftest check-paths-reports-missing-deps
  (let [f (java.io.File/createTempFile "noema-check" ".edn")
        path (.getAbsolutePath f)]
    (spit f (pr-str [{:noema.entity/id :fn/only
                      :noema.entity/type :noema.type/execution-function
                      :noema.entity/deps #{:fn/missing}}]))
    (try
      (let [report (check/check-paths [path] [])]
        (is (some #(= :missing-deps (:noema.check/error %))
                  (:noema.check/errors report)))
        (is (= #{:fn/missing}
               (get-in report [:noema.check/dep-expansion :fn/only
                               :noema.check/missing]))))
      (finally
        (.delete f)))))
