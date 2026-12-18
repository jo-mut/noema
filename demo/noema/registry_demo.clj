(ns noema.registry-demo
  "Read portable EDN declarations and compare registries before and after adding Actons."
  (:require [noema.registry :as reg]))

(def declarations (reg/read-edn-entities "registry/entities.edn"))

(defn- acton? [entity]
  (= :inasisi.type/acton (:noema.entity/type entity)))

(def registry (reg/entities->registry (remove acton? declarations)))
(def extended (reduce reg/register registry (filter acton? declarations)))

(def travel (reg/entity registry :inasisi.garden/travel))
(def read-resource (reg/entity registry :inasisi.activity.resource/read))
(def resources (reg/entity extended :inasisi.acton/resources))

(defn walkthrough []
  (let [activity (reg/entity extended :inasisi.activity.resource/read)]
    {:garden (:noema.entity/key (reg/entity extended (:noema.entity/id travel)))
     :same-activity-by-id-and-key? (= activity (reg/entity extended (:noema.entity/id read-resource)))
     :actons-before (mapv :noema.entity/key (reg/of-type registry :inasisi.type/acton))
     :actons-after (mapv :noema.entity/key (reg/of-type extended :inasisi.type/acton))
     :resource-entities (sort (map :noema.entity/key (reg/tagged extended :domain/resources)))
     :declared-activities (:activities (reg/entity extended :inasisi.acton/resources))}))

(comment
  (walkthrough)
  (reg/entity extended :inasisi.acton/resources)
  (reg/of-type extended :inasisi.type/activity)
  (reg/tagged extended :domain/resources))
