(ns noema.types-demo
  "Application-defined validation and invocation, using the existing video example."
  (:require [noema.exec :as exec]
            [noema.registry :as reg]
            [noema.version :as version]))

(defn valid-activity? [activity]
  (= :read (:effect activity)))

(defn valid-acton? [{:keys [activities behavior]}]
  (and (set? activities)
       (every? simple-keyword? activities)
       (let [handler (:handler behavior)]
         (or (simple-keyword? handler)
             (and (simple-keyword? (:name handler))
                  (version/valid? (:version handler)))))))

(defn invoke-acton [{:keys [activities behavior]} {:keys [activity resource]}]
  (when-not (contains? activities activity)
    (throw (ex-info "unsupported activity" {:activity activity})))
  (exec/exec (:handler behavior) {:resource resource}))

(defn register-types [registry]
  (-> registry
      (reg/register-type {:name :activity :schema valid-activity?})
      (reg/register-type {:name :acton :schema valid-acton? :invoke invoke-acton})))

(defn walkthrough []
  (let [registry (-> (reg/load-registry ["registry/activities.edn" "registry/video.edn"])
                     register-types
                     (reg/bind-sources '[noema.video]))
        activity (reg/entity registry :activity :read-resource)
        request {:activity (:name activity) :resource {:video "clip.mp4"}}]
    {:activity (:name activity)
     :acton :resources
     :result (exec/invoke registry :acton :resources request)}))
