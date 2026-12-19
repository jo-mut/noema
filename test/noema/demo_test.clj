(ns noema.demo-test
  (:require [clojure.edn :as edn]
            [clojure.test :refer [deftest is]]
            [noema.registry :as reg]
            [noema.check :as check]
            [noema.graph :as graph]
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
  (is (= {:garden :travel
          :same-activity-by-id-and-name? true
          :actons-before []
          :actons-after [:resources]
          :resource-entities [:read :resources]
          :declared-activities #{:read}}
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
          :implementation {:id :read
                           :impl :video
                           :version "1.0.0"}
          :result {:video "clip.mp4"}}
         (runtime/bindings-walkthrough))))

(deftest data-uses-unqualified-keywords
  (let [local (reg/load-registry ["registry/entities.edn" "registry/fixtures.edn"]
                                 '[noema.demo-impl])
        report (check/check-paths ["demo/registry/video.edn"] ["demo/noema/video.clj"])
        invalid (try (reg/register local {:type :activity :id "bad"})
                     (catch clojure.lang.ExceptionInfo e (ex-data e)))]
    (is (seq (:explain invalid)))
    (doseq [value [local (graph/build-graph local) report invalid (runtime/bindings-walkthrough)]]
      (is (empty? (filter qualified-keyword? (tree-seq coll? seq value)))))))
