## martian-cljs-http-fetch

A [fetch()](https://developer.mozilla.org/en-US/docs/Web/API/Fetch_API) implementation for Martian

It depends on nothing but Martian itself: the requests are performed by the
global `fetch` function, and no JS interop library, `core.async` or promises
library is needed. Both `bootstrap-openapi`/`bootstrap-swagger` and
`martian.core/response-for` return JavaScript promises, rather than the values
directly:

```clj
(require '[martian.core :as martian])
(require '[martian.cljs-http-fetch :as martian-http])

(-> (martian-http/bootstrap-swagger "")
    (.then (fn [m]
             (println (martian/explore m)))))

(-> (martian-http/bootstrap-openapi "https://api.com/openapi.json")
    (.then (fn [m]
             (-> (martian/response-for m :get-pet {:id 123})
                 (.then (fn [response]
                          (println (:body response))))))))
```

NB: The promise rejects only when the request itself fails, e.g. on a network
error or when it's aborted — any HTTP response, an error one included, resolves.
Check `(:status response)` to tell them apart.

### Options

The `fetch` init options — `:credentials`, `:mode`, `:cache`, `:redirect`,
`:referrer`, `:referrer-policy`, `:integrity`, `:keepalive` and `:signal` — are
passed over to `fetch` as they are, so an `AbortController` signal can be given
in a request to cancel it:

```clj
(-> (martian/response-for m :get-pet {:id 123
                                      :credentials :include
                                      :signal (.-signal controller)})
    (.then (fn [response] ...)))
```

The custom `:request-encoders` and `:response-encoders` are supported as well,
see the `martian.http-clients` namespace.