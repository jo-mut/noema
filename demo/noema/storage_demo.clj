(ns noema.storage-demo
  "Restore a published Acton and invoke an older release."
  (:require [clojure.java.io :as io]
            [noema.exec :as exec]
            [noema.registry :as reg]
            [noema.storage.file :as file]
            [noema.storage.memory :as memory]
            [noema.types-demo :as types]))

(defn walkthrough
  ([] (walkthrough nil))
  ([path]
   (let [store (if path (file/store path) (memory/store))]
     (when-not (and path (.exists (io/file path)))
       (reg/publish! (mapcat reg/read-edn-entities ["registry/activities.edn"
                                                   "registry/versions.edn"])
                     store))
     (let [registry (-> (reg/restore store)
                        types/register-types
                        (reg/bind-sources '[noema.video noema.versions-demo]))
           pin (reg/resolve-version registry :acton :resources "1.0.0")]
       {:id (:id pin)
        :version (:version pin)
        :result (exec/invoke registry :acton pin
                             {:activity :read-resource
                              :resource {:video "clip.mp4" :metadata {:duration 12}}})}))))
