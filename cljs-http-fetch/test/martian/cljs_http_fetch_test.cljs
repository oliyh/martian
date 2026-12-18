(ns martian.cljs-http-fetch-test
  (:require [cljs.test :refer-macros [async deftest is testing]]
            [clojure.string :as str]
            [martian.cljs-http-fetch :as martian-http]
            [martian.core :as martian]
            [martian.encoders :as encoders]
            [martian.interceptors :as i]
            [matcher-combinators.test]
            [schema.core :as s])
  (:require-macros [martian.file :refer [load-local-resource]]))

(def swagger-url "http://localhost:8888/swagger.json")
(def openapi-url "http://localhost:8888/openapi.json")
(def openapi-test-url "http://localhost:8888/openapi-test.json")
(def openapi-test-relative-url-with-servers "/openapi-test.json")
(def openapi-test-relative-url-no-servers "/openapi-relative-url-no-servers-test.json")
(def openapi-test-relative-url-no-servers-leading-path "/api/openapi-relative-url-no-servers-test.json")
(def openapi-coercions-url "http://localhost:8888/openapi-coercions.json")

(defn report-error
  "Reports `err` as a test error without throwing so that an `async` test
   is still able to report itself as done."
  [err]
  (cljs.test/report
    {:type     :error
     :message  (.-message err)
     :actual   err
     :expected :none}))

(defn finish
  "Calls `done` once `p` has settled, reporting the error it rejects with, if any."
  [p done]
  (-> p
      (.then (fn [_] (done)))
      (.catch (fn [err]
                (report-error err)
                (done)))))

(defn- check-api-root
  "Checks that the API root of the instance bootstrapped from `url` is `api-root`."
  [url api-root opts]
  (-> (martian-http/bootstrap-openapi url opts)
      (.then (fn [m]
               (is (= api-root (:api-root m))
                   (str "check the API root for " url))))))

(deftest swagger-http-test
  (async done
    (finish
      (-> (martian-http/bootstrap-swagger swagger-url)
          (.then (fn [m]
                   (testing "server responses"
                     (-> (martian/response-for
                           m :create-pet
                           {:pet {:name "Doggy McDogFace"
                                  :type "Dog"
                                  :age 3}})
                         (.then (fn [create-response]
                                  (is (match? {:status 201
                                               :body {:id 123}}
                                              create-response))
                                  ;; returning a promise from a `.then` continues the chain
                                  (martian/response-for m :get-pet {:id 123})))))))
          (.then (fn [get-response]
                   (is (match? {:body {:name "Doggy McDogFace"
                                       :type "Dog"
                                       :age 3}}
                               get-response)))))
      done)))

(deftest openapi-bootstrap-test
  (async done
    (testing "API root"
      (finish
        (js/Promise.all
          #js[(check-api-root openapi-test-url "https://sandbox.example.com" nil)
              (check-api-root openapi-test-url "https://sandbox.com"
                            {:server-url "https://sandbox.com"})
              (check-api-root openapi-test-url "http://localhost:8888/v3.1"
                            {:server-url "/v3.1"})
              (check-api-root openapi-test-relative-url-with-servers "https://sandbox.example.com" nil)
              (check-api-root openapi-test-relative-url-with-servers "https://example.com"
                            {:server-url "https://example.com"})
              (check-api-root openapi-test-relative-url-no-servers "" nil)
              (check-api-root openapi-test-relative-url-no-servers-leading-path "/api" nil)
              (-> (martian-http/bootstrap-openapi openapi-url)
                  (.then (fn [m]
                           (testing "definition routes"
                             (is (= "http://localhost:8888/openapi/v3" (:api-root m)))
                             (is (contains? (set (map first (martian/explore m))) :get-order-by-id))))))])
        done))))

(deftest missing-openapi-definition-test
  (async done
    (testing "missing definition"
      (-> (martian-http/bootstrap-openapi "http://localhost:8888/missing-openapi.json")
          (.then (fn [m]
                   (cljs.test/report {:type     :fail
                                      :message  "a missing definition must reject"
                                      :actual   m
                                      :expected :none})
                   (done)))
          (.catch (fn [err]
                    (is (str/includes? (.-message err) "Could not load the API definition")
                        "check that the rejection explains itself")
                    (done)))))))

(deftest local-file-test
  (let [m (martian/bootstrap-openapi "https://sandbox.example.com"
                                     (load-local-resource "public/openapi-test.json")
                                     martian-http/default-opts)]
    (is (= "https://sandbox.example.com" (:api-root m)))
    (is (= [[:list-items "Gets a list of items."]]
           (martian/explore m)))))

(deftest normalize-request-test
  (let [m (martian-http/bootstrap "https://api.org"
                             [{:route-name     :create-pet
                               :path-parts     ["/pets/" :id]
                               :method         :post
                               :path-schema    {:id s/Int}
                               :query-schema   {(s/optional-key :ClientId) s/Int
                                                (s/optional-key :tags) [s/Str]}
                               :headers-schema {(s/optional-key :X-Api-Key) s/Str}
                               :body-schema    {(s/optional-key :pet) {:name s/Str}}
                               :consumes       ["application/json"]}])]

    (testing "upper-case method"
      (is (= "POST"
             (.-method (martian-http/normalize-request
                         (martian/request-for m :create-pet {:id 1
                                                             :pet {:name "Fido"}})))))
      (is (= "GET"
             (.-method (martian-http/normalize-request
                         (martian/request-for
                           (martian/bootstrap "https://api.org"
                                              [{:route-name :load-pet
                                                :path-parts ["/pets/" :id]
                                                :method     :get}])
                           :load-pet
                           {:id 1}))))))

    (testing "query params are correctly encoded into the URL"
      (is (= "https://api.org/pets/1?ClientId=2&tags=a&tags=b"
             (martian-http/request-url
               (martian/request-for m :create-pet {:id 1
                                                   :pet {:name "Fido"}
                                                   :client-id 2
                                                   :tags ["a" "b"]})))
          "check the params in both their own and their idiomatic keys"))

    (testing "integrity of headers"
      ;; Header params are given as any other param.
      ;; See `martian.core/request-for`
      (let [init (martian-http/normalize-request
                   (martian/request-for m :create-pet {:id 1
                                                       :pet {:name "Fido"}
                                                       :X-Api-Key "abc"}))]
        (is (= "abc" (aget (.-headers init) "X-Api-Key")))))

    (testing "body is encoded"
      (let [init (martian-http/normalize-request
                   (martian/request-for m :create-pet {:id 1
                                                       :pet {:name "Fido"}}))]
        (is (= "{\"name\":\"Fido\"}" (.-body init))
            "check that the body is encoded according to the handler's `:consumes`")
        (is (= "application/json"
               (aget (.-headers init) "Content-Type"))
            "check the media type of the encoded body")))

    (testing "form params encoded as body when Content-Type: application/x-www-form-urlencoded"
      (let [m (martian-http/bootstrap "https://api.org"
                                 [{:route-name  :create-pet
                                   :path-parts  ["/pets"]
                                   :method      :post
                                   :form-schema {:name s/Str}}])
            init (martian-http/normalize-request
                   (martian/request-for m :create-pet {:name "Fido"}))]
        (is (= "name=Fido" (.-body init)))
        (is (= "application/x-www-form-urlencoded"
               (aget (.-headers init) "Content-Type"))
            "check that the media type of the form params is set")))

    (testing "`fetch` init options"
      (let [signal (.-signal (js/AbortController.))
            m (martian-http/bootstrap "https://api.org"
                                      [{:route-name :load-pet
                                        :path-parts  ["/pets"]
                                        :method      :get}])
            init (martian-http/normalize-request
                   (merge (martian/request-for m :load-pet)
                          {:credentials :include
                           :keepalive   true
                           :signal      signal}))]
        (is (= "include" (.-credentials init)))
        (is (true? (.-keepalive init)))
        (is (= signal (.-signal init)))
        (is (nil? (.-cache init))
            "ensure options not given remain absent")))))

(deftest supported-content-types-test
  (async done
    (finish
      (-> (martian-http/bootstrap-openapi openapi-url)
          (.then (fn [m]
                   (is (= {:encodes ["application/transit+json"
                                     "application/edn"
                                     "application/json"
                                     "application/x-www-form-urlencoded"
                                     "text/plain"
                                     "application/octet-stream"]
                          :decodes ["application/transit+json"
                                    "application/edn"
                                    "application/json"
                                    "application/x-www-form-urlencoded"
                                    "text/plain"
                                    "application/octet-stream"]}
                           (i/supported-content-types (:interceptors m)))))))
      done)))

(defn coercion-check
  "Checks that the request for `route-name` asks for `accept`, and that its
   response is coerced accordingly."
  [done route-name accept]
  (finish
    (-> (martian-http/bootstrap-openapi openapi-coercions-url)
        (.then (fn [m]
                 (is (match? {:headers {"Accept" accept}
                              :as :text}
                             (martian/request-for m route-name))
                         (str "check the request for " route-name))
                 (martian/response-for m route-name)))
        (.then (fn [response]
                 (is (match? {:status 200
                              :body {:message "Here's some text content"}}
                             response)
                     (str "check the response for " route-name)))))
    done))

(deftest response-coercion-edn-test
  (async done
    (testing "application/edn"
      (coercion-check done :get-edn "application/edn"))))

(deftest response-coercion-json-test
  (async done
    (testing "application/json"
      (coercion-check done :get-json "application/json"))))

(deftest response-coercion-transit+json-test
  (async done
    (testing "application/transit+json"
      (coercion-check done :get-transit+json "application/transit+json"))))

(deftest response-coercion-form-data-test
  (async done
    (testing "application/x-www-form-urlencoded"
      (coercion-check done :get-form-data "application/x-www-form-urlencoded"))))

(deftest response-coercion-something-test
  (async done
    (testing "multiple response content types (the default encoders order)"
      (finish
        (-> (martian-http/bootstrap-openapi openapi-coercions-url)
            (.then (fn [m]
                     (is (match? {:produces ["application/transit+json"]}
                                 (martian/handler-for m :get-something)))
                     (is (match? {:headers {"Accept" "application/transit+json"}
                                  :as :text}
                                 (martian/request-for m :get-something)))
                     (martian/response-for m :get-something)))
            (.then (fn [response]
                     (is (match? {:body {:message "Here's some text content"}}
                                 response)))))
        done))))

(deftest response-coercion-anything-test
  (async done
    (testing "any response content type (an operation with a '*/*' response)"
      (finish
        (-> (martian-http/bootstrap-openapi openapi-coercions-url)
            (.then (fn [m]
                     (is (match? {:produces []}
                                 (martian/handler-for m :get-anything)))
                     (let [request (martian/request-for m :get-anything)]
                       (is (= :text (:as request))
                           "check that the body is read as a string")
                       (is (not (contains? (:headers request) "Accept"))
                           "check that the 'Accept' request header is absent")
                       (martian/response-for m :get-anything))))
            (.then (fn [response]
                     (is (match? {:status 200
                                  :body {:message "Here's some text content"}}
                                 response)
                         "check that the body is decoded anyway"))))
        done))))

(deftest response-coercion-custom-encoding-test
  (async done
    (testing "custom encoding (application/magical+json)"
      (let [magical-encoder {:encode (comp str/reverse encoders/json-encode)
                             :decode (comp encoders/json-decode str/reverse)
                             :as :string}
            request-encoders (assoc (encoders/default-encoders)
                                    "application/magical+json" magical-encoder)
            response-encoders (assoc martian-http/default-response-encoders
                                     "application/magical+json" magical-encoder)]
        (finish
          (-> (martian-http/bootstrap-openapi
                openapi-coercions-url
                {:request-encoders request-encoders
                 :response-encoders response-encoders})
              (.then (fn [m]
                       (is (match? {:headers {"Accept" "application/magical+json"}
                                    ;; NB: the `:as` value of the custom encoder
                                    :as :string}
                                   (martian/request-for m :get-magical)))
                       (martian/response-for m :get-magical)))
              (.then (fn [response]
                       (is (match? {:status 200
                                    :body {:message "Here's some text content"}}
                                   response)
                           "check that the custom decoder is applied"))))
          done)))))

(deftest http-error-response-test
  (async done
    (testing "fetch() mechanism successfully conveys HTTP error responses"
      (finish
        (-> (martian-http/bootstrap-swagger swagger-url)
            (.then (fn [m]
                     (martian/response-for m :get-pet {:id 999})))
            (.then (fn [response]
                     (is (= 404 (:status response)))
                     (is (= "No pet found with this id" (:body response))))))
        done))))

(deftest failed-request-rejects-test
  (async done
    (testing "fetch() requests that don't reach their connection destination will reject"
      (let [m (martian-http/bootstrap "http://127.0.0.1:1"
                                      [{:route-name :load-pet
                                        :path-parts  ["/pets"]
                                        :method      :get}])]
        (-> (martian/response-for m :load-pet)
            (.then (fn [response]
                     (cljs.test/report {:type     :fail
                                        :message  "a failed request will reject"
                                        :actual   response
                                        :expected :none})
                     (done)))
            (.catch (fn [_err]
                      (done))))))))