; SPDX-License-Identifier: MIT

(ns martian.cljs-http-fetch
  "Martian HTTP ClojureScript library implementation using Fetch API.
  Requests are performed by (js/fetch) and return JavaScript promises
  that produce return values:

      (-> (martian-http/bootstrap-openapi \"https://test.ing/openapi.json\")
          (.then (fn [m]
                   (-> (martian/response-for m :get-pet {:id 123})
                       (.then (fn [response]
                                (:body response)))))))

  Promises resolve successfully after receiving HTTP responses of any
  kind including error responses, and reject only when the fetch()
  request itself fails to complete (i.e. network error, abort()).

  See https://developer.mozilla.org/en-US/docs/Web/API/Fetch_API"
  (:require
   [clojure.string :as str]
   [martian.core :as martian]
   [martian.encoders :as encoders]
   [martian.http-clients :as hc]
   [martian.interceptors :as i]
   [martian.openapi :as openapi]
   [tripod.context :as tc]))

(defn- ->js-value
  "Converts Clojure keywords (which have no counterpart in JS) into strings."
  [x]
  (if (keyword? x)
    (name x)
    x))

(defn- ->js-object
  "Converts a Clojure map into a plain JS object for `fetch`, essentially
  converting keys into strings. In this way, it differs from (clj->js)."
  [m]
  (reduce-kv (fn [o k v]
               (doto o
                 (aset (name k) (->js-value v))))
             #js {}
             m))

(defn- param->string
  [x]
  (if (keyword? x)
    (name x)
    (str x)))

(defn- encode-params
  "URL-encodes params into string form. Expands Clojure collection values into runs."
  [params]
  (let [url-search-params (js/URLSearchParams.)]
    (doseq [[k v] params]
      (if (coll? v)
        (run! #(.append url-search-params (name k) (param->string %)) v)
        (.append url-search-params (name k) (param->string v))))
    (str url-search-params)))

(defn request-url
  "Returns the URL of a Martian request, appending :query-params."
  [{:keys [url query-params]}]
  (if (seq query-params)
    (str url (if (str/includes? url "?") "&" "?") (encode-params query-params))
    url))

(def form-content-type
  "media-type of a request body built from Martian :form-params."
  "application/x-www-form-urlencoded")

(defn- content-type?
  [k]
  (= "content-type" (str/lower-case (name k))))

(defn- ->headers
  "Returns request headers as a plain JS object. Sets the `Content-Type` of
   a request carrying form params is set, unless one is given."
  [{:keys [headers body form-params]}]
  (let [js-headers (reduce-kv (fn [o k v]
                                (if (some? v)
                                  (doto o
                                    (aset (name k) (->js-value v)))
                                  o))
                              #js {}
                              headers)]
    (when (and (nil? body)
               (seq form-params)
               (not-any? content-type? (keys headers)))
      (aset js-headers "Content-Type" form-content-type))
    js-headers))

(defn- ->body
  "Returns the body of a request: the encoded body as it is, or a URL-encoded
   string built from Martian form params."
  [{:keys [body form-params]}]
  (cond
    (some? body) body
    (seq form-params) (encode-params form-params)
    :else nil))

(def fetch-init-keys
  "The Martian request keys that are handed over to (js/fetch) as they are, e.g.
   `:credentials` for the cookies, or `:signal` for the `AbortController`."
  [:credentials :cache :integrity :keepalive :mode :redirect :referrer :referrer-policy :signal])

(defn normalize-request
  "Converts a Martian request into (js/fetch) options: method, headers, body.
   Any query params are added by (request-url)."
  [{:keys [method] :as request}]
  (->js-object (merge {:method  (str/upper-case (name method))
                       :headers (->headers request)
                       :body    (->body request)}
                      (select-keys request fetch-init-keys))))

(defn- ->headers-map
  "Produces a map of headers from a (js/fetch) response value."
  [^js/Headers headers]
  (into {} (js->clj (js/Array.from (.entries headers)))))

(defn- ->response
  "Converts a (js/fetch) response to a Martian response."
  [^js/Response response body]
  {:status  (.-status response)
   :headers (->headers-map (.-headers response))
   :body    body})

(defn- read-body
  "Returns a promise of a (js/fetch) response body, typed as `as`."
  [^js/Response response as]
  (case as
    (:array-buffer :byte-array) (.arrayBuffer response)
    (.text response)))

(defn- fetch-response
  "Performs the request and resumes the interceptor chain.
  Once the response body is read, the response is decoded
  and its value delivered as a JavaScript promise."
  [ctx request]
  (-> (js/fetch (request-url request)
                (normalize-request request))
      (.then (fn [^js/Response response]
               (-> (read-body response (:as request))
                   (.then (fn [body]
                            (-> (tc/execute (assoc ctx :response (->response response body)))
                                :response))))))))

(def perform-request
  {:name  ::perform-request
   :leave (fn [{:keys [request] :as ctx}]
            (-> ctx
                hc/go-async
                (assoc :response (fetch-response ctx request))))})

(def default-response-encoders
  (encoders/default-encoders))

;; NB: `fetch` coerces no response on its own, so Martian decodes every response
;;     it has an encoder for, and gives a string to the caller otherwise.
(def response-coerce-opts
  {:missing-encoder-as :text
   :default-encoder-as :text})

(def default-interceptors
  (conj martian/default-interceptors
        i/default-encode-request
        (i/coerce-response default-response-encoders response-coerce-opts)
        perform-request))

(def supported-custom-opts
  [:request-encoders :response-encoders])

(defn build-custom-opts
  [opts]
  {:interceptors (hc/update-basic-interceptors
                  default-interceptors
                  (conj {:response-encoders    default-response-encoders
                         :response-coerce-opts response-coerce-opts}
                        opts))})

(def default-opts {:interceptors default-interceptors})

(defn prepare-opts
  [opts]
  (hc/prepare-opts build-custom-opts supported-custom-opts default-opts opts))

(defn bootstrap
  [api-root concise-handlers & [opts]]
  (martian/bootstrap api-root concise-handlers (prepare-opts opts)))

(defn- load-definition
  [url load-opts]
  (let [request (merge {:method :get :url url} load-opts)]
    (-> (js/fetch (request-url request)
                  (normalize-request request))
        (.then (fn [^js/Response response]
                 (when-not (.-ok response)
                   (throw (js/Error. (str "Could not load the API definition from " url
                                          ", response status " (.-status response)))))
                 (.text response)))
        (.then encoders/json-decode))))

(defn bootstrap-openapi
  [url & [{:keys [server-url trim-base-url?] :as opts} load-opts]]
  (-> (load-definition url load-opts)
      (.then (fn [definition]
               (let [raw-base-url (openapi/base-url url server-url definition)
                     base-url     (if trim-base-url?
                                    (str/replace raw-base-url #"/$" "")
                                    raw-base-url)]
                 (martian/bootstrap-openapi base-url definition (prepare-opts opts)))))))

(def bootstrap-swagger bootstrap-openapi)
