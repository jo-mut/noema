(ns noema.demo-impl
  "Greeting functions shared by the runtime walkthrough and tests."
  (:require [noema.exec :as exec]))

(defn ^{:noema.source/id :fn.demo/format}
  format-greeting
  [{:keys [demo/name]}]
  {:demo/message (str "hello, " name)})

(defn ^{:noema.source/id :fn.demo/greet}
  greet
  [arg]
  (exec/exec :fn.demo/format arg))
