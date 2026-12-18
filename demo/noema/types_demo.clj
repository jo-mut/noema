(ns noema.types-demo
  "Application-defined validation and invocation, using the existing video example."
  (:require [noema.exec :as exec]
            [noema.registry :as reg]))

(defn valid-activity? [activity]
  (= :read (:effect activity)))

(defn valid-acton? [{:keys [activities behavior]}]
  (and (set? activities)
       (every? simple-keyword? activities)
       (simple-keyword? (:handler behavior))))

(defn invoke-acton [{:keys [activities behavior]} {:keys [activity resource]}]
  (when-not (contains? activities activity)
    (throw (ex-info "unsupported activity" {:activity activity})))
  (exec/exec (:handler behavior) {:resource resource}))

(defn register-types [registry]
  (-> registry
      (reg/register-type {:key :activity :schema valid-activity?})
      (reg/register-type {:key :acton :schema valid-acton? :invoke invoke-acton})))

(defn walkthrough []
  (let [registry (-> (reg/load-registry ["registry/activities.edn" "registry/video.edn"])
                     register-types
                     (reg/bind-sources '[noema.video]))
        activity (reg/entity registry :activity :read-resource)
        request {:activity (:key activity) :resource {:video "clip.mp4"}}]
    {:activity (:key activity)
     :acton :resources
     :result (exec/invoke registry :acton :resources request)}))
