(ns noema.integrant
  "Optional adapter — not required to use noema.
  Pull selected keys from an Integrant-like system map into an exec arg."
  (:require [noema.registry :as reg]))

(defn arg-from-system
  "Return a map of `keys` taken from `system` (Integrant system or plain map)."
  [system keys]
  (select-keys system keys))

(defn with-system-keys
  "Merge `arg-from-system` into `arg` for the context keys declared on entity `id`."
  ([system id arg]
   (with-system-keys (reg/current) system id arg))
  ([registry system id arg]
   (let [e (reg/entity registry :noema.type/execution-function id)
         ctx (or (:noema.entity/context e) [])]
     (merge (arg-from-system system ctx) arg))))
