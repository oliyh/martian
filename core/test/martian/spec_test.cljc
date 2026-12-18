(ns martian.spec-test
  (:require [clojure.spec.alpha :as spec]
            [clojure.test :refer [deftest is testing]]
            [martian.spec :as mspec]
            [schema.core :as s]))

(defn- valid-status? [status]
  (spec/valid? ::mspec/response-schemas [{:status status :body s/Str}]))

(deftest response-status-spec-test
  (testing "valid statuses"
    (doseq [status [200 599 "2XX" "5XX" :default (s/eq 200) s/Any (s/eq 'default)]]
      (is (valid-status? status) (pr-str status))))

  (testing "invalid statuses"
    (doseq [status [nil 99 600 "200" "2xx" "6XX" "foo" :other 200.5]]
      (is (not (valid-status? status)) (pr-str status))))

  (testing "a response schema without a status is invalid"
    (is (not (spec/valid? ::mspec/response-schemas [{:body s/Str}]))))

  (testing "no response schemas is valid"
    (is (spec/valid? ::mspec/response-schemas nil))
    (is (spec/valid? ::mspec/response-schemas []))))

(deftest handler-response-schemas-spec-test
  (let [handler {:route-name :get-thing :path-parts ["/thing"] :method :get}]
    (is (spec/valid? ::mspec/handler (assoc handler :response-schemas [{:status 200 :body s/Str}])))
    (is (not (spec/valid? ::mspec/handler (assoc handler :response-schemas [{:status "foo"}]))))))
