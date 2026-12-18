(ns noema.exec
  "Named invoke — CLJ only. Holds Vars so with-redefs still works."
  (:require [noema.registry :as reg]))

;; Nested two-argument calls stay in the registry chosen by the outer caller.
(def ^:dynamic ^:private *registry* nil)

(defn exec
  "Invoke entity `id` with one arg map. Optional test inject:
  `(get-in arg [:noema.exec/inject id])` overrides the impl."
  ([id arg]
   (exec (or *registry* (reg/current)) id arg))
  ([registry id arg]
   (let [e (reg/entity registry :noema.type/execution-function id)
         _ (when-not e
             (throw (ex-info (str "unknown entity " id)
                             {:noema.exec/ref id})))
         injected (get-in arg [:noema.exec/inject id])
         impl (or injected (:noema.entity/impl e))
         _ (when-not impl
             (throw (ex-info (str "no impl for " id)
                             {:noema.exec/ref id})))]
     (try
       (binding [*registry* registry]
         (impl arg))
       (catch Exception ex
         (throw (ex-info (str "exec failed for " id)
                         {:noema.exec/ref id
                          :noema.exec/cause ex}
                         ex)))))))
