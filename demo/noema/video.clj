(ns noema.video)

(defn ^{:noema.source/id :read
        :noema.source/impl :video
        :noema.source/version "1.0.0"}
  read-video
  [{:keys [resource]}]
  (select-keys resource [:video]))
