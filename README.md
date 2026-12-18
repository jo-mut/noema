# noema

Small Atlas-like semantic runtime: name functions as entities, declare them in EDN, attach impls via `^{:noema.source/id …}` on `defn`, invoke with `(exec id arg)`, and project declarations into a typed property multigraph `G = (V, E, λ)`.

## Quick shape

```clojure
;; EDN — vector of entity maps
[{:noema.entity/id       :fn.demo/greet
  :noema.entity/type     :noema.type/execution-function
  :noema.entity/tags     #{:demo/hello}
  :noema.entity/docs     "Greet someone."
  :noema.entity/context  [:demo/name]
  :noema.entity/response [:demo/message]
  :noema.entity/deps     #{}}]

;; impl
(defn ^{:noema.source/id :fn.demo/greet}
  greet
  [{:keys [demo/name]}]
  {:demo/message (str "hello, " name)})

(noema.registry/load! ["…/fixtures.edn"] '[my.ns])
(noema.exec/exec :fn.demo/greet {:demo/name "Ada"})
```

## Public surface (v1)

| Fn | Role |
|----|------|
| `noema.registry/load!` | EDN + source/id vars → registry |
| `noema.graph/build-graph` | registry → property multigraph |
| `noema.registry/entity` / `tagged` | lookup |
| `noema.exec/exec` | named invoke (CLJ) |
| `noema.rules/apply-rules!` | categorical select + when/then |
| `noema.check/check-paths` | static check (bb / JVM) |

`run-graph` is experimental / opt-in (not required for named `exec`).

## Runtime demo

Print-driven walkthrough of load → graph → exec → with-redefs → inject → rules → check:

```bash
clojure -M:demo
```

Source: [`dev/noema/runtime_demo.clj`](dev/noema/runtime_demo.clj).

## Develop

```bash
clojure -M:test
bb check
```

No Integrant in core. Keyword root: `noema.*`.
