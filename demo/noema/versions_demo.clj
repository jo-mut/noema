(ns noema.versions-demo
  "Keep an existing Acton pinned while a new compatible version becomes available."
  (:require [noema.exec :as exec]
            [noema.registry :as reg]
            [noema.types-demo :as types]))

(defn ^{:id :read :impl :video :version "1.2.0"}
  read-video-with-metadata
  [{:keys [resource]}]
  (select-keys resource [:video :metadata]))

(defn walkthrough []
  (let [releases (group-by :version (reg/read-edn-entities "registry/versions.edn"))
        base (reg/register-type (reg/load-registry ["registry/activities.edn"])
                                {:name :acton :versioning :version
                                 :schema types/valid-acton? :invoke types/invoke-acton})
        initial (reduce reg/register base (releases "1.0.0"))
        pinned (reg/resolve-version initial :acton :resources "^1.0.0")
        registry (-> (reduce reg/register initial (releases "1.1.0"))
                     (reg/bind-sources '[noema.video noema.versions-demo]))
        upgrade (reg/resolve-version registry :acton (:id pinned) (:requested pinned))
        request {:activity :read-resource
                 :resource {:video "clip.mp4" :metadata {:duration 12}}}
        run (fn [pin]
              {:version (:version pin)
               :result (exec/invoke registry :acton pin request)})]
    {:requested (:requested pinned)
     :pinned (run pinned)
     :upgrade (run upgrade)}))
