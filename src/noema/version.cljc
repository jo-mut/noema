(ns noema.version
  "Release selection for Noema descriptors."
  (:require [clojure.string :as str]))

(defn- parse [v]
  (when (string? v)
    (when-let [[_ x y z pre]
               (re-matches #"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*))?" v)]
      (let [numbers (mapv parse-long [x y z])]
        (when (and (every? some? numbers)
                   (or (nil? pre) (not-any? #(re-matches #"0[0-9]+" %) (str/split pre #"\."))))
          {:numbers numbers :pre pre})))))

(defn valid? [v] (boolean (parse v)))

(defn- compatible? [floor candidate]
  ;; A caret fixes the prefix through the first nonzero number.
  (let [[major minor] floor
        n (cond (pos? major) 1 (pos? minor) 2 :else 3)]
    (and (not (neg? (compare candidate floor)))
         (= (subvec floor 0 n) (subvec candidate 0 n)))))

(defn select
  "Return an exact release or the highest stable release satisfying :latest
  or a caret request. An unsatisfied request returns nil."
  [versions requested]
  (let [caret? (and (string? requested) (str/starts-with? requested "^"))
        floor (when caret? (parse (subs requested 1)))]
    (cond
      (valid? requested) (some #{requested} versions)
      (or (= requested :latest) (and floor (nil? (:pre floor))))
      (->> versions
           (keep (fn [v]
                   (let [{:keys [numbers pre]} (parse v)]
                     (when (and numbers (nil? pre)
                                (or (nil? floor) (compatible? (:numbers floor) numbers)))
                       [numbers v]))))
           (sort-by first) last second)
      :else (throw (ex-info "invalid version request"
                            {:error :invalid-version :requested requested})))))
