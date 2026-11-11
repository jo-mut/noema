(ns graffedia.exec
  "Named invoke — CLJ only. Holds Vars so with-redefs still works."
  (:require [graffedia.registry :as reg]))

(defn exec
  "Invoke entity `id` with one arg map. Optional test inject:
  `(get-in arg [:graffedia.exec/inject id])` overrides the impl."
  ([id arg]
   (exec (reg/current) id arg))
  ([registry id arg]
   (let [e (reg/entity registry id)
         _ (when-not e
             (throw (ex-info (str "unknown entity " id)
                             {:graffedia.exec/ref id})))
         injected (get-in arg [:graffedia.exec/inject id])
         impl (or injected (:graffedia.entity/impl e))
         _ (when-not impl
             (throw (ex-info (str "no impl for " id)
                             {:graffedia.exec/ref id})))]
     (try
       (impl arg)
       (catch Exception ex
         (throw (ex-info (str "exec failed for " id)
                         {:graffedia.exec/ref id
                          :graffedia.exec/cause ex}
                         ex)))))))
