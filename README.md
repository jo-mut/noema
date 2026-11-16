# graffedia

Small Atlas-like semantic runtime: name functions as entities, declare them in EDN, attach impls via `^{:graffedia.source/id …}` on `defn`, invoke with `(exec id arg)`, and project declarations into a typed property multigraph `G = (V, E, λ)`.

## Quick shape

```clojure
;; EDN — vector of entity maps
[{:graffedia.entity/id       :fn.demo/greet
  :graffedia.entity/type     :graffedia.type/execution-function
  :graffedia.entity/tags     #{:demo/hello}
  :graffedia.entity/docs     "Greet someone."
  :graffedia.entity/context  [:demo/name]
  :graffedia.entity/response [:demo/message]
  :graffedia.entity/deps     #{}}]

;; impl
(defn ^{:graffedia.source/id :fn.demo/greet}
  greet
  [{:keys [demo/name]}]
  {:demo/message (str "hello, " name)})

(graffedia.registry/load! ["…/fixtures.edn"] '[my.ns])
(graffedia.exec/exec :fn.demo/greet {:demo/name "Ada"})
```

## Public surface (v1)

| Fn | Role |
|----|------|
| `graffedia.registry/load!` | EDN + source/id vars → registry |
| `graffedia.graph/build-graph` | registry → property multigraph |
| `graffedia.registry/entity` / `tagged` | lookup |
| `graffedia.exec/exec` | named invoke (CLJ) |
| `graffedia.rules/apply-rules!` | categorical select + when/then |
| `graffedia.check/check-paths` | static check (bb / JVM) |

`run-graph` is experimental / opt-in (not required for named `exec`).

## Runtime demo

Print-driven walkthrough of load → graph → exec → with-redefs → inject → rules → check:

```bash
clojure -M:demo
```

Source: [`dev/graffedia/runtime_demo.clj`](dev/graffedia/runtime_demo.clj).

## Develop

```bash
clojure -M:test
bb check
```

No Integrant in core. Keyword root: `graffedia.*`.
