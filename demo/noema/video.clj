(ns noema.video)

(defn ^{:noema.source/id :read} read-video
  [{:keys [resource]}]
  (select-keys resource [:video]))
