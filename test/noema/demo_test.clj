(ns noema.demo-test
  (:require [clojure.test :refer [deftest is]]
            [noema.registry :as reg]
            [noema.registry-demo :as demo]
            [noema.runtime-demo :as runtime]))

(deftest registry-walkthrough
  (is (= {:garden :inasisi.garden/travel
          :same-activity-by-id-and-key? true
          :actons-before []
          :actons-after [:inasisi.acton/resources]
          :resource-entities [:inasisi.activity.resource/read :inasisi.acton/resources]
          :declared-activities #{:inasisi.activity.resource/read}}
         (demo/walkthrough))))

(deftest demo-preserves-the-installed-registry
  (let [previous (reg/current)]
    (try
      (reg/install! demo/extended)
      (with-out-str (runtime/-main))
      (is (identical? demo/extended (reg/current)))
      (finally (reg/install! previous)))))
