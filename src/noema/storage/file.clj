(ns noema.storage.file
  (:require [clojure.java.io :as io]
            [noema.storage.edn :as edn]
            [noema.storage.port :as port])
  (:import [java.io File]
           [java.nio.file CopyOption Files StandardCopyOption]))

(defn- replace-file! [^File file entries]
  (let [text (edn/encode entries)]
    (io/make-parents file)
    (let [tmp (File/createTempFile ".noema-" ".edn" (.getParentFile file))]
      (try
        (spit tmp text :encoding "UTF-8")
        (Files/move (.toPath tmp) (.toPath file)
                    (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE
                                            StandardCopyOption/REPLACE_EXISTING]))
        (finally (.delete tmp))))))

;; Two callers may open separate stores for the same file.
(defonce ^:private write-lock (Object.))

(defn store
  "Open an EDN publication. Use one writer process per file."
  [path]
  (let [file (.getAbsoluteFile (io/file path))]
    (reify port/Storage
      (read-descriptors [_]
        (if (Files/notExists (.toPath file) (make-array java.nio.file.LinkOption 0))
          []
          (edn/read-declarations file)))
      (update-descriptors! [this change]
        (locking write-lock
          (let [[entries result] (change (port/read-descriptors this))]
            (replace-file! file entries)
            result))))))
