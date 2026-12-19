(ns noema.version-test
  (:require [clojure.edn :as edn]
            [clojure.spec.alpha :as s]
            [clojure.test :refer [deftest is]]
            [noema.check :as check]
            [noema.exec :as exec]
            [noema.registry :as reg]
            [noema.specs :as specs]
            [noema.version :as version]
            [noema.versions-demo :as demo]))

(defn- error [f]
  (try (f) nil
       (catch clojure.lang.ExceptionInfo e (:error (ex-data e)))))

(defn- release [v]
  {:type :acton :name :resources :version v})

(deftest selection
  (let [vs ["2.0.0" "3.0.0-rc.1" "1.10.0" "1.2.0" "0.2.4" "0.3.0" "0.0.3" "0.0.4"]]
    (is (= "2.0.0" (version/select vs :latest)))
    (is (= "1.10.0" (version/select vs "^1.2.0")))
    (is (= "1.2.0" (version/select vs "1.2.0")))
    (is (= "3.0.0-rc.1" (version/select vs "3.0.0-rc.1")))
    (is (= "0.2.4" (version/select vs "^0.2.0")))
    (is (= "0.0.3" (version/select vs "^0.0.3")))
    (is (nil? (version/select vs "^1.11.0")))
    (is (nil? (version/select ["2.0.0-rc.1"] :latest)))
    (doseq [bad ["1" "1.0" "01.0.0" "1.2.3-" "^1.2" "1.2.3-00" nil 2]]
      (is (= :invalid-version (error #(version/select vs bad)))))))

(deftest one-identity-many-releases
  (let [base (reg/register-type (reg/entities->registry [])
                                {:name :acton :versioning :version
                                 :invoke (fn [e _] (:version e))})
        a (reg/register base (assoc (release "1.0.0") :tags #{:old}))
        pin (reg/resolve-version a :acton :resources "^1.0.0")
        b (-> a (reg/register (release "2.0.0"))
              (reg/register (release "1.2.0"))
              (reg/register (release "3.0.0-rc.1")))]
    (is (s/valid? ::specs/registry b))
    (is (= {:id (reg/resolve-id b :resources) :type :acton
            :requested "^1.0.0" :version "1.0.0"} pin))
    (is (= "1.0.0" (exec/invoke b :acton pin {})))
    (is (= "1.2.0" (:version (reg/resolve-version b :acton (:id pin) "^1.0.0"))))
    (is (= "2.0.0" (exec/invoke b :acton :resources {})))
    (is (= "1.0.0" (:version (reg/entity b pin))))
    (is (empty? (reg/tagged b :old)))
    (is (= [(reg/entity b :resources)] (reg/of-type b :acton)))
    (is (= :version-not-found (error #(reg/resolve-version b :acton :resources "^4.0.0"))))
    (is (= :version-conflict (error #(reg/register b (assoc (release "1.2.0") :docs "changed")))))
    (is (= :invalid-entity (error #(reg/register base (dissoc (release "1.0.0") :version)))))))

(deftest publication-retains-immutable-history
  (let [file (java.io.File/createTempFile "versions" ".edn")]
    (try
      (spit file "[]")
      (let [first-pub (reg/publish! [(release "1.0.0") (release "1.1.0")] file)
            pin (reg/resolve-version first-pub :acton :resources :latest)
            newer (reg/publish! [(release "1.10.0")] file)
            saved (slurp file)]
        (is (= newer (reg/load-registry [file])))
        (is (= 3 (count (reg/read-edn-entities file))))
        (is (= (:id pin) (reg/resolve-id newer :resources)))
        (is (= "1.1.0" (:version (reg/entity newer pin))))
        (is (= "1.10.0" (:version (reg/entity newer :resources))))
        (is (= :version-conflict
               (error #(reg/publish! [(assoc (release "1.0.0") :docs "edited")] file))))
        (is (= saved (slurp file)))
        (is (= newer (reg/publish! [(release "1.10.0")] file))))
      (finally (.delete file)))))

(deftest version-policies-and-revisions
  (let [base (-> (reg/entities->registry [])
                 (reg/register-type {:name :garden :versioning :revision})
                 (reg/register-type {:name :temporary :versioning :none}))
        garden {:type :garden :name :travel :revision 0}
        a (reg/register base garden)
        b (reg/register a (assoc garden :revision 1))]
    (is (= 1 (:revision (reg/entity b :travel))))
    (is (= b (reg/merge-registries b a)))
    (is (= :revision-conflict (error #(reg/register b garden))))
    (is (= :invalid-entity (error #(reg/register base (assoc garden :version "1.0.0")))))
    (is (= :invalid-entity (error #(reg/register base (dissoc garden :revision)))))
    (is (= :invalid-entity (error #(reg/register base (assoc garden :type :temporary)))))
    (is (= :invalid-entity (error #(reg/register a (assoc garden :revision -1)))))
    (is (= :invalid-type (error #(reg/register-type base {:name :x :versioning :bad}))))))

(deftest merged-histories
  (let [id (random-uuid)
        a (reg/entities->registry [(assoc (release "1.0.0") :id id)])
        b (reg/entities->registry [(assoc (release "2.0.0") :id id)])
        c (reg/entities->registry [(assoc (release "1.0.0") :id id :docs "conflict")])
        r (reg/merge-registries b a)]
    (is (= r (reg/merge-registries a b a)))
    (is (= :version-conflict (error #(reg/merge-registries a c))))
    (is (= "1.0.0" (:version (reg/resolve-version r :acton id "^1.0.0"))))
    (is (= "2.0.0" (:version (reg/entity r id))))
    (is (= :ambiguous-name
           (error #(reg/resolve-version (reg/merge-registries r (reg/entities->registry [(release "1.2.0")]))
                                        :acton :resources :latest))))))

(deftest pinned-implementation-survives-reload
  (let [file (java.io.File/createTempFile "noema-release-" ".edn")
        releases (group-by :version (reg/read-edn-entities "registry/versions.edn"))
        sources '[noema.video noema.versions-demo]
        input {:resource {:video "clip.mp4" :metadata {:duration 12}}}]
    (try
      (spit file "[]")
      (let [first-pub (reg/publish! (releases "1.0.0") file)
            pin (edn/read-string (pr-str (reg/resolve-version first-pub :execution-function :read :latest)))
            second-pub (reg/publish! (releases "1.1.0") file)
            bound (reg/load-registry [file] sources)
            upgrade (reg/resolve-version bound :execution-function :read "^1.0.0")]
        (is (= 4 (count (reg/read-edn-entities file))))
        (is (= (:id pin) (:id upgrade)))
        (is (= {:video "clip.mp4"} (exec/exec bound pin input)))
        (is (= (:resource input) (exec/exec bound upgrade input) (exec/exec bound :read input)))
        (is (= "1.2.0" (-> (reg/entity bound upgrade) :impl meta :version)))
        (is (= bound (reg/merge-registries bound second-pub)))
        (is (= :entity-without-source (error #(reg/bind-sources second-pub '[noema.video]))))
        (is (= :entity-without-source
               (-> (check/check-paths [file] ["demo/noema/video.clj"]) :errors first :error)))
        (is (empty? (:errors (check/check-paths [file] ["demo/noema/video.clj"
                                                       "demo/noema/versions_demo.clj"])))))
      (finally (.delete file)))))

(deftest versioned-bindings-by-name
  (let [ref {:name :read :version "1.0.0"}
        r (reg/entities->registry [(assoc ref :type :execution-function)])
        bound (reg/attach-impls r {ref identity})]
    (is (= (:id (reg/entity r ref)) (reg/resolve-id r :execution-function :read)))
    (is (= {:name "Ada"} (exec/exec bound ref {:name "Ada"})))))

(deftest implementation-matching
  (let [f {:type :execution-function :name :read :version "1.0.0"}
        r (reg/entities->registry [f])]
    (is (= {:video "one"}
           (exec/exec (reg/bind-sources r '[noema.video noema.versions-demo])
                      :read {:resource {:video "one" :metadata :ignored}})))
    (is (= :entity-without-source
           (error #(reg/bind-sources r '[noema.versions-demo]))))
    (is (= :entity-without-source
           (error #(reg/bind-sources
                    (reg/entities->registry [(assoc f :implementation {:id :other})])
                    '[noema.video]))))
    (is (= :duplicate-implementations
           (error #(reg/bind-sources (reg/entities->registry [(dissoc f :version)])
                                     '[noema.video noema.versions-demo]))))
    (is (= :invalid-entity
           (error #(reg/entities->registry [(assoc f :implementation {:version "^1.0.0"})]))))
    (is (= :invalid-version
           (error #(reg/resolve-implementations r [{:id :read :version "invalid"}]))))))

(deftest prereleases-require-an-exact-request
  (let [r (reg/entities->registry [(release "2.0.0-beta.1")])
        pin (reg/resolve-version r :acton :resources "2.0.0-beta.1")]
    (is (nil? (reg/entity r :resources)))
    (is (empty? (reg/of-type r :acton)))
    (is (= "2.0.0-beta.1" (:version (reg/entity r pin))))
    (is (= :version-not-found (error #(reg/resolve-version r :acton :resources :latest))))
    (is (nil? (reg/entity r :activity pin)))
    (is (nil? (reg/entity r (assoc pin :version "9.0.0"))))))

(deftest revision-publishing-does-not-roll-back
  (let [file (java.io.File/createTempFile "noema-revision-" ".edn")
        garden {:type :garden :name :travel :revision 4}]
    (try
      (spit file "[]")
      (let [original (reg/publish! [garden] file)
            advanced (reg/publish! [(assoc garden :revision 5)] file)]
        (is (= (reg/resolve-id original :travel) (reg/resolve-id advanced :travel)))
        (is (= :revision-conflict (error #(reg/publish! [garden] file))))
        (is (= :revision-conflict (error #(reg/publish! [(assoc garden :revision 5 :title "Changed")] file))))
        (is (= advanced (reg/load-registry [file]))))
      (finally (.delete file)))))

(deftest demo-pins-both-acton-and-handler
  (let [installed (reg/current)]
    (is (= {:requested "^1.0.0"
            :pinned {:version "1.0.0" :result {:video "clip.mp4"}}
            :upgrade {:version "1.1.0" :result {:video "clip.mp4" :metadata {:duration 12}}}}
           (demo/walkthrough)))
    (is (identical? installed (reg/current)))))
