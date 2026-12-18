(ns noema.demo-test
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]
            [noema.registry :as reg]
            [noema.registry-demo :as demo]
            [noema.runtime-demo :as runtime]))

(deftest portable-declarations
  (let [entities (reg/read-edn-entities "registry/entities.edn")
        restored (edn/read-string (pr-str entities))]
    (is (= entities restored))
    (is (= demo/extended (reg/entities->registry (reverse restored))))
    (is (= demo/read-resource
           (reg/entity demo/extended #uuid "236ef283-ab96-420e-920c-76cae907b640")))))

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

(deftest local-binding-walkthrough
  (is (= {:handler :read
          :same-id? true
          :implementation {:noema.source/id :read
                           :noema.source/impl :video
                           :noema.source/version "1.0.0"}
          :result {:video "clip.mp4"}
          :installed-registry-unchanged? true}
         (runtime/bindings-walkthrough))))
