(ns noema.exec
  "Invoke entities using trusted type definitions from the selected registry."
  (:require [noema.registry :as reg]))

;; Nested calls inherit the registry selected by the outer caller.
(def ^:dynamic ^:private *registry* nil)

(defn invoke
  "Resolve a typed name or UUID and call the type's (invoke entity arg)."
  ([type ref arg]
   (invoke (or *registry* (reg/current)) type ref arg))
  ([registry type ref arg]
   (let [definition (get-in registry [:types type])
         entity (reg/entity registry type ref)
         handler (:invoke definition)
         context {:type type :ref ref}]
     (when-not definition
       (throw (ex-info "unregistered entity type" (assoc context :error :unregistered-type))))
     (when-not entity
       (throw (ex-info "unknown entity" (assoc context :error :unknown-entity))))
     (when-not handler
       (throw (ex-info "entity type has no invocation" (assoc context :error :not-invocable))))
     (binding [*registry* registry]
       (try
         ;; Apply a test override only to the exact function reference requested.
         (let [override (when (= type :execution-function) (get-in arg [:inject ref]))]
           (handler (cond-> entity override (assoc :impl override)) arg))
         (catch clojure.lang.ExceptionInfo ex (throw ex))
         (catch Exception ex
           (throw (ex-info "entity invocation failed"
                           (assoc context :error :invocation-failed :id (:id entity))
                           ex))))))))

(defn exec
  "Invoke an execution function. Optional :inject overrides are for trusted tests."
  ([ref arg] (invoke :execution-function ref arg))
  ([registry ref arg] (invoke registry :execution-function ref arg)))
