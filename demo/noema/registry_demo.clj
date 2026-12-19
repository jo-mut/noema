(ns noema.registry-demo
  "Read portable EDN declarations and compare registries before and after adding Actons."
  (:require [noema.registry :as reg]))

(def declarations (reg/read-edn-entities "registry/entities.edn"))

(defn- acton? [entity]
  (= :acton (:type entity)))

(def registry (reg/entities->registry (remove acton? declarations)))
(def extended (reduce reg/register registry (filter acton? declarations)))

(def travel (reg/entity registry :travel))
(def read-resource (reg/entity registry :read))
(def resources (reg/entity extended :resources))

(defn walkthrough []
  (let [activity (reg/entity extended :read)]
    {:garden (:name (reg/entity extended (:id travel)))
     :same-activity-by-id-and-name? (= activity (reg/entity extended (:id read-resource)))
     :actons-before (mapv :name (reg/of-type registry :acton))
     :actons-after (mapv :name (reg/of-type extended :acton))
     :resource-entities (sort (map :name (reg/tagged extended :resources)))
     :declared-activities (:activities (reg/entity extended :resources))}))

(comment
  (walkthrough)
  (reg/entity extended :resources)
  (reg/of-type extended :activity)
  (reg/tagged extended :resources))
