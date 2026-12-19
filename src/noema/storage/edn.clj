(ns noema.storage.edn
  "EDN shared by the built-in storage adapters and declaration reader."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]))

(defn read-declarations [source]
  (try
    (with-open [r (java.io.PushbackReader. (io/reader source :encoding "UTF-8"))]
      (let [eof (Object.)
            data (edn/read {:eof eof} r)]
        (when-not (and (vector? data) (identical? eof (edn/read {:eof eof} r)))
          (throw (ex-info "expected one EDN vector" {:path source :error :bad-edn-shape})))
        (doseq [[index entity] (map-indexed vector data)]
          (when (and (map? entity) (contains? entity :impl))
            (throw (ex-info "implementations must be bound by the host"
                            {:path source :index index :error :embedded-implementation}))))
        data))
    (catch clojure.lang.ExceptionInfo e (throw e))
    (catch Exception e
      (throw (ex-info "cannot read registry EDN" {:path source :error :invalid-edn} e)))))

(defn encode [entities]
  (let [text (binding [*print-length* nil *print-level* nil *print-namespace-maps* false
                       *print-meta* false *print-dup* false *print-readably* true]
               (prn-str entities))]
    (when-not (= entities (read-declarations (java.io.StringReader. text)))
      (throw (ex-info "entities must round-trip as EDN" {:error :invalid-edn})))
    text))
