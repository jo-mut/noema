(ns noema.publication-demo
  "Two independent developers both use :resources and :read."
  (:require [clojure.java.io :as io]
            [noema.exec :as exec]
            [noema.registry :as reg]))

(defn- publish-reader [directory filename source-ns]
  (let [declarations (reg/read-edn-entities (str "registry/" filename))
        local (reg/publish! declarations (io/file directory filename))
        bound (reg/attach-impls local (reg/collect-source-vars [source-ns]))
        acton (reg/entity bound :inasisi.type/acton :resources)
        handler (get-in acton [:behavior :handler])
        function (reg/entity bound :noema.type/execution-function handler)]
    (when-not function
      (throw (ex-info "unknown Acton handler" {:handler handler})))
    {:registry bound :handler (:noema.entity/id function)}))

(defn walkthrough [directory]
  (let [video (publish-reader directory "video.edn" 'noema.video)
        metadata (publish-reader directory "metadata.edn" 'noema.metadata)
        combined (reg/merge-registries (:registry video) (:registry metadata))
        input {:resource {:video "clip.mp4" :metadata {:duration 12}}}]
    (mapv (fn [{:keys [handler]}]
            {:id handler
             :docs (:noema.entity/docs (reg/entity combined handler))
             :result (exec/exec combined handler input)})
          [video metadata])))

(defn -main [directory]
  (doseq [result (walkthrough directory)]
    (prn result)))
