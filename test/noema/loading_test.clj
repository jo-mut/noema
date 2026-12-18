(ns noema.loading-test
  (:require [clojure.test :refer [deftest is]]
            [noema.check :as check]
            [noema.demo-impl :as impl]
            [noema.exec :as exec]
            [noema.registry :as reg]
            [noema.video :as video]))

(def paths ["registry/entities.edn" "registry/fixtures.edn"])

(deftest load-declarations-then-bind
  (let [installed (reg/current)
        data (reg/load-registry paths)
        bound (reg/bind-sources data '[noema.demo-impl])
        again (reg/load-registry paths '[noema.demo-impl])]
    (is (= 5 (count (:noema.registry/entities data))))
    (is (= bound again))
    (is (= (reg/entity data :inasisi.acton/resources)
           (reg/entity bound :inasisi.acton/resources)))
    (is (not-any? :noema.entity/impl (vals (:noema.registry/entities data))))
    (is (thrown? clojure.lang.ExceptionInfo (exec/exec data :fn.demo/greet {})))
    (is (= #'impl/greet (:noema.entity/impl (reg/entity bound :fn.demo/greet))))
    (is (identical? installed (reg/current)))))

(deftest nested-calls-follow-the-explicit-registry
  (let [installed (reg/current)
        local (reg/load-registry paths '[noema.demo-impl])
        arg {:demo/name "Ada"}]
    (try
      (reg/install! (reg/attach-impls local {:fn.demo/format (constantly :global)} false))
      (is (= {:demo/message "hello, Ada"} (exec/exec local :fn.demo/greet arg)))
      (is (= :global (exec/exec :fn.demo/greet arg)))
      (with-redefs [impl/format-greeting (constantly :redefined)]
        (is (= :redefined (exec/exec local :fn.demo/greet arg))))
      (is (= :injected (exec/exec local :fn.demo/greet
                                {:noema.exec/inject {:fn.demo/format (constantly :injected)}})))
      (is (= :global (exec/exec :fn.demo/format arg)))
      (finally (reg/install! installed)))))

(deftest metadata-on-the-var-and-in-static-reports
  (let [registry (reg/load-registry ["registry/video.edn"] '[noema.video])
        function (reg/entity registry :read)
        metadata (meta (:noema.entity/impl function))
        source (first (check/source-ids-in-file "demo/noema/video.clj"))]
    (is (uuid? (:noema.entity/id function)))
    (is (= #'video/read-video (:noema.entity/impl function)))
    (is (= :read (:id source) (:noema.source/id metadata)))
    (is (= :video (:noema.source/impl metadata) (:noema.source/impl source)))
    (is (= "1.0.0" (:noema.source/version metadata) (:noema.source/version source)))
    (is (not (contains? function :noema.entity/version)))))

(deftest binding-errors-leave-the-current-registry-alone
  (let [installed (reg/current)]
    (doseq [[files sources] [[paths []]
                             [["registry/entities.edn"] '[noema.video]]
                             [["registry/video.edn"] '[noema.video noema.metadata]]
                             [["registry/video.edn"] '[noema.loading-test]]]]
      (is (thrown? clojure.lang.ExceptionInfo (reg/load! files sources)))
      (is (identical? installed (reg/current))))))

(def ^{:noema.source/id :read} invalid-binding :a-keyword)

(deftest edn-loads-data-only
  (let [file (java.io.File/createTempFile "noema-loading" ".edn")
        path (.getAbsolutePath file)]
    (try
      (doseq [text ["[#:noema.entity{:type :noema.type/execution-function :key :x :impl :x}]"
                    "[] []"
                    "[#=(throw (Exception.))]"]]
        (spit file text)
        (is (thrown? clojure.lang.ExceptionInfo (reg/load-registry [path])))
        (is (seq (:noema.check/errors (check/check-paths [path] [])))))
      (finally (.delete file)))))

(deftest static-checks-follow-public-function-metadata
  (let [file (java.io.File/createTempFile "noema-sources" ".clj")
        path (.getAbsolutePath file)]
    (try
      (spit file (str "(defn- ^{:noema.source/id :hidden} hidden [] nil)\n"
                      "(defn ^{:private true :noema.source/id :secret} secret [] nil)\n"
                      "(defn data [] {:noema.source/id :body})\n"
                      "(defn reader \"Read\" {:noema.source/id :read "
                      ":noema.source/version \"2.0.0\"} [] nil)\n"))
      (is (= [{:path path :id :read :noema.source/version "2.0.0"}]
             (check/source-ids-in-file path)))
      (finally (.delete file)))))
