(ns noema.storage.memory
  (:require [noema.storage.edn :as edn]
            [noema.storage.port :as port]))

(defn store
  "Create an independent in-memory store. Keep only EDN so reads cannot
  expose host objects or share mutable data with the caller."
  []
  (let [state (atom "[]")]
    (reify port/Storage
      (read-descriptors [_]
        (edn/read-declarations (java.io.StringReader. @state)))
      (update-descriptors! [this change]
        (locking state
          (let [[entries result] (change (port/read-descriptors this))]
            (reset! state (edn/encode entries))
            result))))))
