(ns martian.interceptors-test
  (:require [martian.interceptors :as i]
            [martian.encoders :as encoders]
            [tripod.context :as tc]
            [schema.core :as s]
            #?(:clj  [clojure.test :refer [deftest is testing]]
               :cljs [cljs.test :refer-macros [deftest testing is]])))

#?(:cljs
   (def Throwable js/Error))

(deftest encode-request-test
  (let [i i/default-encode-request]

    #?(:bb nil
       :default
       (testing "simple encoders"
         (let [body {:the "wheels"
                     :on "the"
                     :bus ["go" "round" "and" "round"]}]
           (testing "form"
             (is (= {:body #?(:clj  "the=wheels&on=the&bus=go&bus=round&bus=and&bus=round"
                              :cljs "the=wheels&on=the&bus=go%2Cround%2Cand%2Cround")
                     :headers {"Content-Type" "application/x-www-form-urlencoded"}}
                    (:request ((:enter i) {:request {:body body}
                                           :handler {:consumes ["application/x-www-form-urlencoded"]}}))))))))

    (testing "complex encoders"
      (let [body {:the {:wheels ["on" "the" "bus"]}
                  :go {:round {:and "round"}}}]
        (testing "json"
          (is (= {:body (encoders/json-encode body)
                  :headers {"Content-Type" "application/json"}}
                 (:request ((:enter i) {:request {:body body}
                                        :handler {:consumes ["application/json"]}})))))

        (testing "edn"
          (is (= {:body (encoders/edn-encode body)
                  :headers {"Content-Type" "application/edn"}}
                 (:request ((:enter i) {:request {:body body}
                                        :handler {:consumes ["application/edn"]}})))))

        (testing "transit"
          (testing "+json"
            (is (= {:body body
                    :headers {"Content-Type" "application/transit+json"}}
                   (-> ((:enter i) {:request {:body body}
                                    :handler {:consumes ["application/transit+json"]}})
                       :request
                       (update :body #(encoders/transit-decode % :json))))))

          #?(:bb nil
             :clj
             (testing "+msgpack"
               (is (= {:body body
                       :headers {"Content-Type" "application/transit+msgpack"}}
                      (-> ((:enter i) {:request {:body body}
                                       :handler {:consumes ["application/transit+msgpack"]}})
                          :request
                          (update :body #(encoders/transit-decode % :msgpack)))))))))

      #?(:clj
         (testing "multipart"
           (let [body {:alpha 12345
                       :omega "abc"}
                 i (i/encode-request
                     (assoc (encoders/default-encoders)
                       "multipart/form-data" {:encode encoders/multipart-encode}))]
             (is (= {:multipart [{:name "alpha" :content "12345"}
                                 {:name "omega" :content "abc"}]
                     :headers nil}
                    (:request ((:enter i) {:request {:body body}
                                           :handler {:consumes ["multipart/form-data"]}}))))))))))

(defn- stub-response
  ([content-type-val body]
   (stub-response :content-type content-type-val body))
  ([content-type-key content-type-val body]
   {:name ::stub-response
    :enter (fn [ctx]
             (assoc ctx :response {:body body
                                   :headers {content-type-key content-type-val}}))}))

(deftest coerce-response-test
  (let [i i/default-coerce-response]

    (testing "missing circuit, no encoder found and auto-coercion happens:"
      #?(:bb nil
         :default
         (testing "simple decoders"
           (let [body {:the "wheels"
                       :on "the"
                       :bus ["go" "round" "and" "round"]}]
             (testing "form"
               (let [ctx (tc/enqueue* {} [i (stub-response "application/x-www-form-urlencoded"
                                                           "the=wheels&on=the&bus=go&bus=round&bus=and&bus=round")])]
                 (is (= body
                        (-> (tc/execute ctx) :response :body))))))))

      (testing "complex decoders"
        (let [body {:the {:wheels ["on" "the" "bus"]}
                    :go {:round {:and "round"}}}]
          (testing "json"
            (let [ctx (tc/enqueue* {} [i (stub-response "application/json" (encoders/json-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body)))))

          (testing "edn"
            (let [ctx (tc/enqueue* {} [i (stub-response "application/edn" (encoders/edn-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body)))))

          (testing "transit"
            (testing "+json"
              (let [ctx (tc/enqueue* {} [i (stub-response "application/transit+json"
                                                          (encoders/transit-encode body :json))])]
                (is (= body
                       (-> (tc/execute ctx) :response :body)))))

            #?(:bb nil
               :clj
               (testing "+msgpack"
                 (let [ctx (tc/enqueue* {} [i (stub-response "application/transit+msgpack"
                                                             (encoders/transit-encode body :msgpack))])]
                   (is (= body
                          (-> (tc/execute ctx) :response :body)))))))))

      (testing "alternative content-type header"
        (let [body {:the {:wheels ["on" "the" "bus"]}
                    :go {:round {:and "round"}}}]
          (testing "Content-Type"
            (let [ctx (tc/enqueue* {} [i (stub-response "Content-Type" "application/json" (encoders/json-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body)))))

          (testing "content-type"
            (let [ctx (tc/enqueue* {} [i (stub-response "content-type" "application/json" (encoders/json-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body))))))))

    (testing "default circuit, when encoder found but has no `:as` value:"
      #?(:bb nil
         :default
         (testing "simple decoders"
           (let [body {:the "wheels"
                       :on "the"
                       :bus ["go" "round" "and" "round"]}]
             (testing "form"
               (let [ctx (tc/enqueue* {:handler {:produces ["application/x-www-form-urlencoded"]}}
                                      [i (stub-response "application/x-www-form-urlencoded"
                                                        "the=wheels&on=the&bus=go&bus=round&bus=and&bus=round")])]
                 (is (= body
                        (-> (tc/execute ctx) :response :body))))))))

      (testing "complex decoders"
        (let [body {:the {:wheels ["on" "the" "bus"]}
                    :go {:round {:and "round"}}}]
          (testing "json"
            (let [ctx (tc/enqueue* {:handler {:produces ["application/json"]}}
                                   [i (stub-response "application/json" (encoders/json-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body)))))

          (testing "edn"
            (let [ctx (tc/enqueue* {:handler {:produces ["application/edn"]}}
                                   [i (stub-response "application/edn" (encoders/edn-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body)))))

          (testing "transit"
            (testing "+json"
              (let [ctx (tc/enqueue* {:handler {:produces ["application/transit+json"]}}
                                     [i (stub-response "application/transit+json"
                                                       (encoders/transit-encode body :json))])]
                (is (= body
                       (-> (tc/execute ctx) :response :body))))))))

      (testing "alternative content-type header"
        (let [body {:the {:wheels ["on" "the" "bus"]}
                    :go {:round {:and "round"}}}]
          (testing "Content-Type"
            (let [ctx (tc/enqueue* {:handler {:produces ["application/json"]}}
                                   [i (stub-response "Content-Type" "application/json" (encoders/json-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body)))))

          (testing "content-type"
            (let [ctx (tc/enqueue* {:handler {:produces ["application/json"]}}
                                   [i (stub-response "content-type" "application/json" (encoders/json-encode body))])]
              (is (= body
                     (-> (tc/execute ctx) :response :body))))))))

    (testing "encoder circuit, when encoder found and has an `:as` value:"
      (testing "complex decoders"
        (let [body {:the {:wheels ["on" "the" "bus"]}
                    :go {:round {:and "round"}}}]
          (testing "transit"
            #?(:bb nil
               :clj
               (testing "+msgpack"
                 (let [ctx (tc/enqueue* {:handler {:produces ["application/transit+msgpack"]}}
                                        [i (stub-response "application/transit+msgpack"
                                                          (encoders/transit-encode body :msgpack))])]
                   (is (= body
                          (-> (tc/execute ctx) :response :body))))))))))))

(deftest custom-encoding-test
  (testing "a user can support an encoding that martian doesn't know about by default"
    (let [reverse-string #(apply str (reverse %))
          encoders (assoc (encoders/default-encoders)
                          "text/magical+json" {:encode (comp reverse-string encoders/json-encode)
                                               :decode (comp #(encoders/json-decode % keyword) reverse-string)
                                               :as :magic})
          body {:the {:wheels ["on" "the" "bus"]}
                :go {:round {:and "round"}}}
          encoded-body (-> body encoders/json-encode reverse-string)
          ctx (tc/enqueue* {:request {:body body}
                              :handler {:consumes ["text/magical+json"]
                                        :produces ["text/magical+json"]}}
                             [(i/encode-request encoders)
                              (i/coerce-response encoders)
                              (stub-response "text/magical+json" encoded-body)])
          result (tc/execute ctx)]

      (is (= {:body encoded-body
              :headers {"Content-Type" "text/magical+json"
                        "Accept" "text/magical+json"}
              :as :magic}
             (:request result)))

      (is (= {:body body
              :headers {:content-type "text/magical+json"}}
             (:response result))))))

(deftest auto-encoder-test
  (testing "when the server speaks a language martian doesn't understand it leaves it alone"
    (let [reverse-string #(apply str (reverse %))
          body {:the {:wheels ["on" "the" "bus"]}
                :go {:round {:and "round"}}}
          encoded-body (-> body encoders/json-encode reverse-string)
          ctx (tc/enqueue* {:request {:body encoded-body
                                        :headers {"Content-Type" "text/magical+json"
                                                  "Accept" "text/magical+json"}}
                              :handler {:consumes ["text/magical+json"]
                                        :produces ["text/magical+json"]}}
                             [i/default-encode-request
                              i/default-coerce-response
                              (stub-response "text/magical+json" encoded-body)])
          result (tc/execute ctx)]

      (is (= {:body encoded-body
              :headers {"Content-Type" "text/magical+json"
                        "Accept" "text/magical+json"}
              :as :auto}
             (:request result)))

      (is (= {:body encoded-body
              :headers {:content-type "text/magical+json"}}
             (:response result))))))

(deftest supported-content-types-test
  (testing "picks up the supported content-types from the encoding/decoding interceptors"
    (let [encode-request i/default-encode-request
          coerce-response (i/coerce-response (assoc (encoders/default-encoders)
                                                    "text/magical+json" {:encode encoders/json-encode
                                                                         :decode #(encoders/json-decode % keyword)
                                                                         :as :magic}))]

      (is (= {:encodes #?(:bb   ["application/transit+json"
                                 "application/edn"
                                 "application/json"
                                 "text/plain"
                                 "application/octet-stream"]
                          :clj  ["application/transit+msgpack"
                                 "application/transit+json"
                                 "application/edn"
                                 "application/json"
                                 "application/x-www-form-urlencoded"
                                 "text/plain"
                                 "application/octet-stream"]
                          :cljs ["application/transit+json"
                                 "application/edn"
                                 "application/json"
                                 "application/x-www-form-urlencoded"
                                 "text/plain"
                                 "application/octet-stream"])
              :decodes #?(:bb   ["application/transit+json"
                                 "application/edn"
                                 "application/json"
                                 "text/magical+json"
                                 "text/plain"
                                 "application/octet-stream"]
                          :clj  ["application/transit+msgpack"
                                 "application/transit+json"
                                 "application/edn"
                                 "application/json"
                                 "application/x-www-form-urlencoded"
                                 "text/magical+json"
                                 "text/plain"
                                 "application/octet-stream"]
                          :cljs ["application/transit+json"
                                 "application/edn"
                                 "application/json"
                                 "application/x-www-form-urlencoded"
                                 "text/magical+json"
                                 "text/plain"
                                 "application/octet-stream"])}
             (i/supported-content-types [encode-request coerce-response]))))))

(deftest validate-response-test
  (let [handler {:response-schemas [{:status (s/eq 200),
                                     :body {(s/optional-key :name) (s/maybe s/Str),
                                            (s/optional-key :age) (s/maybe s/Int),
                                            (s/optional-key :type) (s/maybe s/Str)}}
                                    {:status (s/eq 400)
                                     :body s/Str}
                                    {:status (s/eq 404)
                                     :body s/Str}]}
        happy? (fn [response & [strict?]]
                 (let [ctx {:response response
                            :handler handler}]
                   (= ctx ((:leave (i/validate-response-body {:strict? strict?})) ctx))))]

    (is (happy? {:status 200
                 :body {:name "Dupont"
                        :age 4
                        :type "Goldfish"}}))

    (is (happy? {:status 400
                 :body "You must supply a pet id"}))

    (is (happy? {:status 404
                 :body "No pet with that id"}))

    (is (thrown-with-msg?
         Throwable
         #"Value does not match schema"
         (happy? {:status 200
                  :body "Here is you pet :)"})))

    (is (thrown-with-msg?
         Throwable
         #"Value does not match schema"
         (happy? {:status 400
                  :body {:message "Bad times"}})))


    (testing "does not allow responses that aren't defined in strict mode"
      (is (thrown-with-msg?
           Throwable
           #"No response body schema found for status 500"
           (happy? {:status 500
                    :body {:message "That did not go well"}}
                   true))))

    (testing "allows responses that aren't defined in non-strict mode"
      (is (happy? {:status 500
                   :body {:message "That did not go well"}}
                  false))))

  (let [handler {:response-schemas [{:status (s/eq 200) :body s/Str}
                                    {:status (s/eq 204) :body nil}]}
        happy? (fn [response strict?]
                 (let [ctx {:response response :handler handler}]
                   (= ctx ((:leave (i/validate-response-body {:strict? strict?})) ctx))))]
    (testing "a response whose schema describes no body expects none, even in strict mode"
      (doseq [strict? [false true]
              body [nil ""]]
        (is (happy? {:status 204 :body body} strict?) (pr-str [strict? body]))))

    (testing "a body where the schema describes none is an error in strict mode only"
      (is (happy? {:status 204 :body "unexpected"} false))
      (is (thrown-with-msg? Throwable #"No response body schema found for status 204"
                            (happy? {:status 204 :body "unexpected"} true)))))

  (let [happy? (fn [response-schemas response strict?]
                 (let [ctx {:response response :handler {:response-schemas response-schemas}}]
                   (= ctx ((:leave (i/validate-response-body {:strict? strict?})) ctx))))
        default {:status s/Any :body {:message s/Str}}
        range-2XX {:status (s/constrained s/Int #(<= 200 % 299)) :body s/Str}]
    (testing "a status uses its own response, not a `default` with a body"
      (doseq [strict? [false true]]
        (is (happy? [{:status (s/eq 204) :body nil} default] {:status 204 :body nil} strict?))
        (is (happy? [default {:status (s/eq 200) :body {:name s/Str}}] {:status 200 :body {:name "n"}} strict?)
            "whatever their order")
        (is (happy? [{:status (s/eq 204) :body nil} default] {:status 500 :body {:message "m"}} strict?))
        (is (thrown-with-msg? Throwable #"Value does not match schema"
                              (happy? [{:status (s/eq 204) :body nil} default] {:status 500 :body "oops"} strict?)))))

    (testing "a Swagger `default` response, whose status is the symbol `default`, covers the other statuses"
      (let [swagger-default {:status (s/eq 'default) :body {:message s/Str}}]
        (doseq [strict? [false true]]
          (is (happy? [{:status (s/eq 204) :body nil} swagger-default] {:status 204 :body nil} strict?))
          (is (happy? [swagger-default {:status (s/eq 200) :body {:name s/Str}}] {:status 200 :body {:name "n"}} strict?)
              "whatever their order")
          (is (happy? [{:status (s/eq 200) :body s/Str} swagger-default] {:status 500 :body {:message "m"}} strict?))
          (is (thrown-with-msg? Throwable #"Value does not match schema"
                                (happy? [{:status (s/eq 200) :body s/Str} swagger-default] {:status 500 :body "oops"} strict?))))))

    (testing "an exact code wins over the range that covers it"
      (is (happy? [range-2XX {:status (s/eq 200) :body {:name s/Str}}] {:status 200 :body {:name "n"}} true))
      (is (happy? [range-2XX {:status (s/eq 200) :body {:name s/Str}}] {:status 201 :body "created"} true)))

    (testing "a response without a status, e.g. an HTTP client's error, isn't validated"
      (doseq [strict? [false true]
              response [{:error (ex-info "Connection refused" {})}
                        {:body "oops"}
                        {:status nil :body {:message 1}}]]
        (is (happy? [range-2XX default] response strict?) (pr-str [strict? (keys response)]))))))

(deftest validate-response-by-status-data-test
  (let [handler {:response-schemas [{:status :default :body s/Str}
                                    {:status "2XX" :body {:id s/Int}}
                                    {:status 204 :body (s/eq nil)}]}
        valid? (fn [response]
                 (let [ctx {:response response :handler handler}]
                   (= ctx ((:leave (i/validate-response-body {:strict? true})) ctx))))]
    (testing "the most specific status matching a response wins"
      (is (valid? {:status 204 :body nil}) "an exact code before a range")
      (is (valid? {:status 200 :body {:id 1}}) "a range before `:default`")
      (is (valid? {:status 503 :body "Unavailable"}) "`:default` for any other code"))

    (testing "the body is validated against the matched status's schema"
      (is (thrown-with-msg? Throwable #"Value does not match schema"
                            (valid? {:status 201 :body "Created"}))))

    (testing "a response without a status, e.g. an HTTP client's error, isn't validated"
      (is (valid? {:error (ex-info "Connection refused" {})}))
      (is (valid? {:body "oops"}))
      (is (valid? {:status nil :body {:id "x"}})))))
