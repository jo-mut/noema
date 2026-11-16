(ns graffedia.check-test
  (:require [clojure.test :refer [deftest is testing]]
            [graffedia.check :as check]))

(deftest expand-deps-transitive
  (let [id->deps {:fn/a #{:fn/b}
                  :fn/b #{:fn/c}
                  :fn/c #{}}]
    (is (= {:graffedia.check/direct #{:fn/b}
            :graffedia.check/expanded #{:fn/b :fn/c}
            :graffedia.check/missing #{}}
           (check/expand-deps id->deps :fn/a)))))

(deftest expand-deps-missing
  (let [id->deps {:fn/a #{:fn/ghost}}
        exp (check/expand-deps id->deps :fn/a)]
    (is (= #{:fn/ghost} (:graffedia.check/direct exp)))
    (is (= #{:fn/ghost} (:graffedia.check/expanded exp)))
    (is (= #{:fn/ghost} (:graffedia.check/missing exp)))))

(deftest check-paths-reports-missing-deps
  (let [f (java.io.File/createTempFile "graffedia-check" ".edn")
        path (.getAbsolutePath f)]
    (spit f (pr-str [{:graffedia.entity/id :fn/only
                      :graffedia.entity/type :graffedia.type/execution-function
                      :graffedia.entity/deps #{:fn/missing}}]))
    (try
      (let [report (check/check-paths [path] [])]
        (is (some #(= :missing-deps (:graffedia.check/error %))
                  (:graffedia.check/errors report)))
        (is (= #{:fn/missing}
               (get-in report [:graffedia.check/dep-expansion :fn/only
                               :graffedia.check/missing]))))
      (finally
        (.delete f)))))
