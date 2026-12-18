(ns noema.demo-impl
  "Greeting functions shared by the runtime walkthrough and tests."
  (:require [noema.exec :as exec]))

(defn ^{:id :format}
  format-greeting
  [{:keys [name]}]
  {:message (str "hello, " name)})

(defn ^{:id :greet}
  greet
  [arg]
  (exec/exec :format arg))
