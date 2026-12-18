(ns noema.demo-impl
  "Fixture impls for registry/exec tests."
  (:require [noema.exec :as exec]))

(defn ^{:noema.source/id :fn.demo/format}
  format-greeting
  [{:keys [demo/name]}]
  {:demo/message (str "hello, " name)})

(defn ^{:noema.source/id :fn.demo/greet}
  greet
  [arg]
  (exec/exec :fn.demo/format arg))
