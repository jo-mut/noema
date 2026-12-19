(ns noema.types-test
  (:require [clojure.spec.alpha :as s]
            [clojure.test :refer [deftest is]]
            [noema.check :as check]
            [noema.exec :as exec]
            [noema.types-demo :as demo]
            [noema.registry :as reg]
            [noema.specs :as specs]))

(def activity {:type :activity :name :read :effect :read})
(def acton {:type :acton :name :read :activities #{:read}})
(def activity-type {:name :activity :schema #(= :read (:effect %))})
(def acton-type
  {:name :acton
   :schema #(set? (:activities %))
   :invoke (fn [entity request] [(:name entity) request])})

(defn- error [f]
  (try (f) nil
       (catch clojure.lang.ExceptionInfo e (:error (ex-data e)))))

(deftest type-registration-validates-existing-and-new-descriptors
  (let [base (reg/entities->registry [])
        typed (reg/register-type base acton-type)
        invalid (dissoc acton :activities)
        untyped (reg/register base invalid)]
    (is (s/valid? ::specs/registry typed))
    (is (= acton-type (get-in typed [:types :acton])))
    (is (nil? (get-in base [:types :acton])))
    (is (= :invalid-entity (error #(reg/register typed invalid))))
    (is (= :invalid-entity (error #(reg/register-type untyped acton-type))))
    (is (= :invalid-entity (error #(reg/register typed (assoc acton :tags [])))))
    (is (= :duplicate-type (error #(reg/register-type typed acton-type))))
    (is (= :duplicate-type (error #(reg/register-type base {:name :execution-function}))))
    (doseq [definition [nil {} {:name "acton"} {:name :a :schema :field}
                        {:name :a :invoke :read} {:name :a :invoke {}}]]
      (is (= :invalid-type (error #(reg/register-type base definition)))))))

(deftest invocation-is-type-scoped
  (let [installed (reg/current)
        local (-> (reg/entities->registry [activity acton])
                  (reg/register-type activity-type)
                  (reg/register-type acton-type))
        id (reg/resolve-id local :acton :read)]
    (is (= :read (:effect (reg/entity local :activity :read))))
    (is (= [:read {:value 3}] (exec/invoke local :acton :read {:value 3})
           (exec/invoke local :acton id {:value 3})
           (exec/invoke local :acton (str id) {:value 3})))
    (is (= :not-invocable (error #(exec/invoke local :activity :read {}))))
    (is (= :unknown-entity (error #(exec/invoke local :activity id {}))))
    (is (= :unknown-entity (error #(exec/invoke local :acton :missing {}))))
    (is (= :unregistered-type
           (error #(exec/invoke (reg/entities->registry [acton]) :acton :read {}))))
    (is (identical? installed (reg/current)))))

(deftest independent-types-and-merges
  (let [a (-> (reg/entities->registry [acton])
              (reg/register-type acton-type))
        b (-> (reg/entities->registry [acton])
              (reg/register-type (assoc acton-type :invoke (constantly :other))))
        c (-> (reg/entities->registry [activity])
              (reg/register-type activity-type))
        combined (reg/merge-registries a c)]
    (is (= [:read {}] (exec/invoke a :acton :read {})))
    (is (= :other (exec/invoke b :acton :read {})))
    (is (= :conflicting-type (error #(reg/merge-registries a b))))
    (is (= [:read {}] (exec/invoke combined :acton :read {})))
    (is (= combined (reg/merge-registries combined a)))
    (is (= :invalid-entity
           (error #(reg/merge-registries a (reg/entities->registry [{:type :acton :name :bad}])))))
    (is (= :not-invocable (error #(exec/invoke combined :activity :read {}))))))

(deftest nested-function-invocation-stays-local
  (let [local (-> (reg/load-registry ["registry/video.edn"] '[noema.video])
                  (reg/register-type {:name :acton
                                      :invoke (fn [acton request]
                                                (exec/exec (get-in acton [:behavior :handler]) request))}))
        input {:resource {:video "local.mp4"}}]
    (is (= {:video "local.mp4"} (exec/invoke local :acton :resources input)
           (exec/invoke local :execution-function :read input)
           (exec/exec local :read input)))
    (is (= :test (exec/invoke local :acton :resources {:inject {:read (constantly :test)}})))
    (is (= :missing-implementation
           (error #(exec/invoke (reg/load-registry ["registry/video.edn"])
                                :execution-function :read {}))))))

(deftest type-schemas-on-publication-and-checking
  (let [file (java.io.File/createTempFile "noema-types-" ".edn")
        registry (reg/register-type (reg/entities->registry [activity]) acton-type)]
    (try
      (spit file "[]")
      (let [local (reg/publish! registry [acton] file)
            before (slurp file)
            descriptors (reg/read-edn-entities file)]
        (is (= [:read {}] (exec/invoke local :acton :read {})))
        (is (= [(assoc acton :id (reg/resolve-id local :read))] descriptors))
        (is (= :invalid-entity
               (error #(reg/publish! registry [(dissoc acton :activities)] file))))
        (is (= before (slurp file)))
        (is (empty? (:errors (check/check-paths registry [file] []))))
        (spit file (pr-str [(dissoc acton :activities)
                            {:type :execution-function :name :bad :deps 1}]))
        (is (= [:invalid-entity :invalid-entity]
               (mapv :error (:errors (check/check-paths registry [file] []))))))
      (finally (.delete file)))))

(deftest data-cannot-install-invocation-code
  (let [r (-> (reg/entities->registry [(assoc activity :invoke :read)])
              (reg/register-type activity-type))]
    (is (= :not-invocable (error #(exec/invoke r :activity :read {}))))))

(deftest installed-types-and-compiled-schemas
  (let [previous (reg/current)
        r (-> (reg/entities->registry [])
              (reg/register-type {:name :garden
                                  :schema (s/spec #(string? (:title %)))
                                  :invoke (fn [garden _] (:title garden))})
              (reg/register {:name :travel :type :garden :title "Travel"}))]
    (try
      (reg/install! r)
      (is (= "Travel" (exec/invoke :garden :travel {})))
      (is (= :invalid-entity (error #(reg/register r {:name :other :type :garden}))))
      (finally (reg/install! previous)))))

(deftest types-walkthrough
  (let [previous (reg/current)]
    (is (= {:activity :read-resource :acton :resources :result {:video "clip.mp4"}}
           (demo/walkthrough)))
    (is (identical? previous (reg/current)))
    (is (empty? (:errors (check/check-paths
                          (demo/register-types (reg/entities->registry []))
                          ["demo/registry/activities.edn" "demo/registry/video.edn"]
                          ["demo/noema/video.clj"]))))))

(deftest merged-invocations-use-the-requested-identity
  (let [a (demo/register-types (reg/load-registry ["registry/video.edn"] '[noema.video]))
        b (demo/register-types (reg/load-registry ["registry/metadata.edn"] '[noema.metadata]))
        combined (reg/merge-registries a b)
        video-id (reg/resolve-id a :read)
        input {:resource {:video "original.mp4"} :inject {:read (constantly :override)}}]
    (is (= :ambiguous-name (error #(exec/invoke combined :acton :resources input))))
    (is (= :ambiguous-name (error #(exec/invoke combined :execution-function :read input))))
    (is (= {:video "original.mp4"} (exec/invoke combined :execution-function video-id input)))
    (is (= :override (exec/exec a :read input)))))
