(ns noema.metadata)

(defn ^{:id :read} read-metadata
  [{:keys [resource]}]
  (select-keys resource [:metadata]))
