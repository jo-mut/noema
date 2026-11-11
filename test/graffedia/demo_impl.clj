(ns graffedia.demo-impl
  "Fixture impls for registry/exec tests."
  (:require [graffedia.exec :as exec]))

(defn ^{:graffedia.source/id :fn.demo/format}
  format-greeting
  [{:keys [demo/name]}]
  {:demo/message (str "hello, " name)})

(defn ^{:graffedia.source/id :fn.demo/greet}
  greet
  [arg]
  (exec/exec :fn.demo/format arg))
