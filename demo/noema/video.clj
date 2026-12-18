(ns noema.video)

(defn ^{:id :read
        :impl :video
        :version "1.0.0"}
  read-video
  [{:keys [resource]}]
  (select-keys resource [:video]))
