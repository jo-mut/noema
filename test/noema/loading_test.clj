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
    (is (= 5 (count (:entities data))))
    (is (= bound (reg/bind-sources data '[noema.demo-impl])))
    ;; A fresh load assigns new IDs only to declarations that omit them.
    (is (= (reg/entity bound :read) (reg/entity again :read)))
    (doseq [name [:greet :format]]
      (let [a (reg/entity bound name)
            b (reg/entity again name)]
        (is (= (:id a) (reg/resolve-id data :execution-function name)))
        (is (not= (:id a) (:id b)))
        (is (= (dissoc a :id) (dissoc b :id)))))
    (is (= (reg/entity data :resources)
           (reg/entity bound :resources)))
    (is (not-any? :impl (vals (:entities data))))
    (is (thrown? clojure.lang.ExceptionInfo (exec/exec data :greet {})))
    (is (= #'impl/greet (:impl (reg/entity bound :greet))))
    (is (identical? installed (reg/current)))))

(deftest nested-calls-follow-the-explicit-registry
  (let [installed (reg/current)
        local (reg/load-registry paths '[noema.demo-impl])
        arg {:name "Ada"}]
    (try
      (reg/install! (reg/attach-impls local {:format (constantly :global)} false))
      (is (= {:message "hello, Ada"} (exec/exec local :greet arg)))
      (is (= :global (exec/exec :greet arg)))
      (with-redefs [impl/format-greeting (constantly :redefined)]
        (is (= :redefined (exec/exec local :greet arg))))
      (is (= :injected (exec/exec local :greet
                                {:inject {:format (constantly :injected)}})))
      (is (= :global (exec/exec :format arg)))
      (finally (reg/install! installed)))))

(deftest metadata-on-the-var-and-in-static-reports
  (let [registry (reg/load-registry ["registry/video.edn"] '[noema.video])
        function (reg/entity registry :read)
        metadata (meta (:impl function))
        source (first (check/source-ids-in-file "demo/noema/video.clj"))]
    (is (uuid? (:id function)))
    (is (= #'video/read-video (:impl function)))
    (is (= :read (:name function) (:id source) (:id metadata)))
    (is (= 'read-video (:name metadata)))
    (is (= #{(:id function)} (get-in registry [:name->type->ids :read :execution-function])))
    (is (= :video (:impl metadata) (:impl source)))
    (is (= "1.0.0" (:version metadata) (:version source)))
    (is (not (contains? function :version)))))

(deftest binding-errors-leave-the-current-registry-alone
  (let [installed (reg/current)]
    (doseq [[files sources] [[paths []]
                             [["registry/entities.edn"] '[noema.video]]
                             [["registry/video.edn"] '[noema.video noema.metadata]]
                             [["registry/video.edn"] '[noema.loading-test]]]]
      (is (thrown? clojure.lang.ExceptionInfo (reg/load! files sources)))
      (is (identical? installed (reg/current))))))

(def ^{:id :read} invalid-binding :a-keyword)

(deftest edn-loads-data-only
  (let [file (java.io.File/createTempFile "noema-loading" ".edn")
        path (.getAbsolutePath file)]
    (try
      (doseq [text ["[{:type :execution-function :name :x :impl :x}]"
                    "[] []"
                    "[#=(throw (Exception.))]"]]
        (spit file text)
        (is (thrown? clojure.lang.ExceptionInfo (reg/load-registry [path])))
        (is (seq (:errors (check/check-paths [path] [])))))
      (finally (.delete file)))))

(deftest static-checks-follow-public-function-metadata
  (let [file (java.io.File/createTempFile "noema-sources" ".clj")
        path (.getAbsolutePath file)]
    (try
      (spit file (str "(defn- ^{:id :hidden} hidden [] nil)\n"
                      "(defn ^{:private true :id :secret} secret [] nil)\n"
                      "(defn data [] {:id :body})\n"
                      "(defn reader \"Read\" {:id :read "
                      ":version \"2.0.0\"} [] nil)\n"))
      (is (= [{:path path :id :read :version "2.0.0"}]
             (check/source-ids-in-file path)))
      (finally (.delete file)))))
