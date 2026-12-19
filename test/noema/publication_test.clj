(ns noema.publication-test
  (:require [clojure.test :refer [deftest is]]
            [noema.check :as check]
            [noema.exec :as exec]
            [noema.graph :as graph]
            [noema.publication-demo :as demo]
            [noema.query :as q]
            [noema.registry :as reg]))

(def read-function
  {:type :execution-function :name :read})
(def activity {:type :activity :name :read})

(defn- with-publication [f]
  (let [file (java.io.File/createTempFile "noema-" ".edn")]
    (try
      (spit file "[]")
      (f (.getPath file))
      (finally (.delete file)))))

(deftest implicit-and-explicit-identity
  (let [id (random-uuid)
        explicit (assoc activity :id id)
        registry (reg/entities->registry [explicit read-function])]
    (is (= id (reg/resolve-id registry :activity :read)))
    (is (uuid? (reg/resolve-id registry :execution-function :read)))
    (is (thrown? clojure.lang.ExceptionInfo (reg/register registry activity)))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/register registry (assoc activity :id nil))))))

(deftest republishing-preserves-identity
  (with-publication
    (fn [path]
      (let [first-reg (reg/publish! [read-function activity] path)
            next-reg (reg/publish! [(assoc activity :docs "Updated") read-function] path)
            reloaded (reg/entities->registry (reg/read-edn-entities path))
            id (reg/resolve-id first-reg :activity :read)]
        (is (= next-reg reloaded))
        (is (= id (reg/resolve-id next-reg :activity :read)))
        (is (= "Updated" (:docs (reg/entity reloaded id))))
        (is (= (reg/resolve-id first-reg :execution-function :read)
               (reg/resolve-id next-reg :execution-function :read)))
        (let [before (slurp path)]
          (doseq [bad [[activity activity]
                       [(assoc activity :id (random-uuid))]
                       [(assoc activity :id nil)]
                       [(assoc read-function :impl identity)]]]
            (is (thrown? clojure.lang.ExceptionInfo (reg/publish! bad path)))
            (is (= before (slurp path)))))
        (let [renamed (assoc activity :id id :name :fetch)]
          (is (= renamed (reg/entity (reg/publish! [renamed] path) id))))))))

(deftest independent-publications-can-share-a-function-name
  (with-publication
    (fn [video]
      (with-publication
        (fn [metadata]
          (let [publish (fn [path result]
                          (reg/attach-impls (reg/publish! [read-function] path)
                                            {:read (constantly result)}))
                a (publish video :video)
                b (publish metadata :metadata)
                combined (reg/merge-registries a b)
                ids (mapv #(reg/resolve-id % :read) [a b])]
            (is (apply not= ids))
            (is (= [:video :metadata] (mapv #(exec/exec combined % {}) ids)))
            (is (= (set ids) (set (map :id (reg/of-type combined :execution-function)))))
            (is (thrown? clojure.lang.ExceptionInfo (reg/entity combined :read)))
            (is (thrown? clojure.lang.ExceptionInfo (exec/exec combined :read {})))))))))

(deftest dependencies-stay-local-across-merge
  (with-publication
    (fn [path]
      (let [caller (assoc read-function :name :fetch :deps #{:read})
            declarations [caller read-function activity]
            a (reg/publish! declarations path)
            b (reg/entities->registry declarations)
            combined (reg/merge-registries a b)
            read-id #(reg/resolve-id % :execution-function :read)
            g (graph/build-graph combined)]
        (is (= #{(read-id a)} (:deps (first (reg/read-edn-entities path)))))
        (is (empty? (:errors (check/check-paths [path] []))))
        (is (= 4 (count (:vertices g))))
        (doseq [r [a b]]
          (let [caller-id (reg/resolve-id r :fetch)]
            (is (= #{caller-id} (q/blast-radius (graph/build-graph r) (read-id r))))
            (is (= #{caller-id} (q/blast-radius g (read-id r))))))))))

(deftest invalid-previous-publication-is-preserved
  (with-publication
    (fn [path]
      (doseq [original [(pr-str [activity]) "[] []" "{}"]]
        (spit path original)
        (is (thrown? clojure.lang.ExceptionInfo (reg/publish! [activity] path)))
        (is (= original (slurp path)))))))

(deftest publication-rename-preserves-the-original-uuid
  (with-publication
    (fn [path]
      (let [id (random-uuid)
            old (pr-str [{:id id :key :read :type :activity}])]
        (spit path old)
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #":key to :name"
                              (reg/publish! [activity] path)))
        (is (= old (slurp path)))
        (spit path (pr-str [(assoc activity :id id)]))
        (is (= id (reg/resolve-id (reg/publish! [activity] path) :activity :read)))))))

(deftest metadata-is-local-to-the-declarations
  (let [edn ["demo/registry/video.edn"]
        sources ["demo/noema/video.clj" "demo/noema/metadata.clj"]]
    (is (empty? (:errors (check/check-paths edn (take 1 sources)))))
    (is (= [:duplicate-implementations]
           (mapv :error (:errors (check/check-paths edn sources)))))
    (is (thrown? clojure.lang.ExceptionInfo
                 (reg/collect-source-vars '[noema.video noema.metadata])))))

(deftest demo-publishes-and-reloads
  (let [directory (.toFile (java.nio.file.Files/createTempDirectory
                            "noema-test-" (make-array java.nio.file.attribute.FileAttribute 0)))
        previous (reg/current)]
    (try
      (let [results (demo/walkthrough directory)]
        (is (= results (demo/walkthrough directory)))
        (is (apply not= (map :id results)))
        (is (= [{:video "clip.mp4"} {:metadata {:duration 12}}] (mapv :result results)))
        (is (identical? previous (reg/current)))
        (let [file (java.io.File. directory "video.edn")
              reloaded (reg/load! [file] '[noema.video])]
          (is (= (:id (first results)) (reg/resolve-id reloaded :read)))
          (is (= {:video "other"} (exec/exec :read {:resource {:video "other"}})))))
      (finally
        (reg/install! previous)
        (doseq [file (.listFiles directory)] (.delete file))
        (.delete directory)))))
