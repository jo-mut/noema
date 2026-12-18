(ns noema.registry-demo
  "A Garden, an Activity and an Acton as ordinary Clojure data."
  (:require [noema.registry :as reg]))

(def travel
  #:noema.entity{:id #uuid "b8d442ea-5ed4-4497-ba88-dcafea102a4b"
                 :key :inasisi.garden/travel
                 :type :inasisi.type/garden
                 :tags #{:domain/travel}})

(def read-resource
  #:noema.entity{:id #uuid "236ef283-ab96-420e-920c-76cae907b640"
                 :key :inasisi.activity.resource/read
                 :type :inasisi.type/activity
                 :tags #{:domain/resources}})

(def resources
  {:noema.entity/id   #uuid "43ee4dfa-5be6-497f-81b2-ff68da246ae1"
   :noema.entity/key  :inasisi.acton/resources
   :noema.entity/type :inasisi.type/acton
   :noema.entity/tags #{:domain/resources}
   :activities        #{:inasisi.activity.resource/read}})

(def registry (reg/entities->registry [travel read-resource]))
(def extended (reg/register registry resources))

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
