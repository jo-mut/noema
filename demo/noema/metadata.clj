(ns noema.metadata)

(defn ^{:noema.source/id :read} read-metadata
  [{:keys [resource]}]
  (select-keys resource [:metadata]))
