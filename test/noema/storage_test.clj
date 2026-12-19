(ns noema.storage-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [noema.exec :as exec]
            [noema.registry :as reg]
            [noema.storage-demo :as demo]
            [noema.storage.file :as file]
            [noema.storage.memory :as memory]
            [noema.storage.port :as port]
            [noema.types-demo :as types]))

(defn- with-file [f]
  (let [dir (.toFile (java.nio.file.Files/createTempDirectory
                      "noema-storage-" (make-array java.nio.file.attribute.FileAttribute 0)))]
    (try
      (f (io/file dir "registry.edn"))
      (finally
        (doseq [child (.listFiles dir)] (.delete child))
        (.delete dir)))))

(defn- with-stores [f]
  (testing "memory"
    (let [store (memory/store)]
      (f (constantly store))))
  (testing "file"
    (with-file (fn [path] (f #(file/store path))))))

(def request {:activity :read-resource
              :resource {:video "clip.mp4" :metadata {:duration 12}}})

(deftest bound-registry-round-trip
  (with-stores
    (fn [open]
      (let [previous (reg/current)
            sources '[noema.video noema.versions-demo]
            local (-> (reg/load-registry ["registry/activities.edn" "registry/versions.edn"])
                      types/register-types
                      (reg/bind-sources sources))
            pin (reg/resolve-version local :acton :resources "1.0.0")]
        (is (empty? (reg/descriptors (reg/restore (open)))))
        (reg/save! local (open))
        (let [entries (port/read-descriptors (open))
              data (reg/restore (open))
              restored (-> data types/register-types (reg/bind-sources sources))]
          (is (= 5 (count entries)))
          (is (every? #(uuid? (:id %)) entries))
          (is (not-any? #(contains? % :impl) entries))
          (is (nil? (get-in data [:types :acton])))
          (is (= local restored))
          (is (thrown? clojure.lang.ExceptionInfo (reg/bind-sources data '[noema.video])))
          (is (= {:video "clip.mp4"} (exec/invoke restored :acton pin request)))
          (is (= (:resource request) (exec/invoke restored :acton :resources request)))
          (is (identical? previous (reg/current))))))))

(deftest publication-is-atomic
  (with-stores
    (fn [open]
      (let [garden {:name :travel :type :garden :revision 2 :tags #{:resources}}
            release {:name :read :type :execution-function :version "1.0.0"}
            original (reg/publish! [garden release] (open))
            id (reg/resolve-id original :travel)]
        (doseq [invalid [[(assoc garden :revision 1)]
                         [(assoc garden :id (random-uuid))]
                         [(assoc release :docs "conflict")]
                         [(assoc release :impl identity)]
                         [{:type :activity :name :bad :nested {:f identity}}]]]
          (is (thrown? clojure.lang.ExceptionInfo (reg/publish! invalid (open))))
          (is (= original (reg/restore (open)))))
        (is (thrown? clojure.lang.ExceptionInfo (reg/save! nil (open))))
        (is (= original (reg/restore (open))))
        (reg/publish! [(assoc garden :revision 3 :tags #{:travel})] (open))
        (let [restored (reg/restore (open))]
          (is (= 3 (:revision (reg/entity restored id))))
          (is (= [id] (mapv :id (reg/tagged restored :travel))))
          (is (empty? (reg/tagged restored :resources)))
          (is (= (reg/entity original :read) (reg/entity restored :read))))))))

(deftest independent-readers-retain-their-scope
  (with-stores
    (fn [open]
      (let [other (memory/store)
            publish (fn [path store] (reg/publish! (reg/read-edn-entities path) store))
            video (publish "registry/video.edn" (open))
            metadata (publish "registry/metadata.edn" other)
            ids (mapv #(reg/resolve-id % :read) [video metadata])
            combined (reg/merge-registries
                      (reg/bind-sources (reg/restore (open)) '[noema.video])
                      (reg/bind-sources (reg/restore other) '[noema.metadata]))]
        (is (apply not= ids))
        (is (thrown? clojure.lang.ExceptionInfo (reg/entity combined :read)))
        (is (= [{:video "clip.mp4"} {:metadata {:duration 12}}]
               (mapv #(exec/exec combined % request) ids)))))))

(deftest concurrent-publication-retains-releases
  (with-stores
    (fn [open]
      (let [versions ["1.0.0" "1.1.0" "1.2.0"]
            writes (mapv (fn [v]
                           (future (reg/publish! [{:name :read :type :execution-function
                                                   :version v}] (open)))) versions)
            ids (mapv #(reg/resolve-id @% :read) writes)]
        (is (apply = ids))
        (is (= (set versions) (set (map :version (reg/descriptors (reg/restore (open)))))))))))

(deftest corrupt-publications-are-never-replaced
  (with-file
    (fn [path]
      (doseq [bad ["" "[" "[] []" "{}" "[{:type :activity :name :read}]"
                   "[{:type :activity :id 42}]"
                   (pr-str [{:id (random-uuid) :type :execution-function :impl :video}])]]
        (spit path bad)
        (is (thrown? clojure.lang.ExceptionInfo (reg/restore (file/store path))))
        (is (thrown? clojure.lang.ExceptionInfo (reg/publish! [] (file/store path))))
        (is (= bad (slurp path)))))))

(deftest storage-demo-reopens-the-same-publication
  (with-file
    (fn [path]
      (let [result (demo/walkthrough path)]
        (is (uuid? (:id result)))
        (is (= "1.0.0" (:version result)))
        (is (= {:video "clip.mp4"} (:result result)))
        (is (= result (demo/walkthrough path)))))))
