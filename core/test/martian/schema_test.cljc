(ns martian.schema-test
  (:require [martian.schema :as schema]
            [matcher-combinators.test]
            [schema.core :as s]
            [schema-tools.core :as st]
            [schema-tools.coerce :as stc]
            #?(:clj [clojure.test :refer [deftest testing is]]
               :cljs [cljs.test :refer-macros [deftest testing is]]))
  #?(:clj (:import [clojure.lang ExceptionInfo])))

#?(:cljs
   (def Throwable js/Error))

(def cannot-coerce-pattern #"Could not coerce value to schema")

(deftest free-form-object-test
  (let [schema (schema/make-schema {:definitions
                                    {:Body55523       {:type                 "object"
                                                       :properties           {:age    {:$ref "#/definitions/Body55523Age"}
                                                                              :name   {:$ref "#/definitions/Body55523Name"}
                                                                              :colour {:$ref "#/definitions/Body55523Colour"}}
                                                       :additionalProperties false
                                                       :required             ["name"]}
                                     :Body55523Age    {:type "object" :additionalProperties {}}
                                     :Body55523Name   {:type "object" :additionalProperties {}}
                                     :Body55523Colour {:type "object" :additionalProperties {}}}}
                                   {:in          "body"
                                    :name        "Body55523"
                                    :description ""
                                    :required    true
                                    :schema      {:$ref "#/definitions/Body55523"}})]
    (is (= {:name                    {s/Any s/Any}
            (s/optional-key :age)    (s/maybe {s/Any s/Any})
            (s/optional-key :colour) (s/maybe {s/Any s/Any})}
           schema))))

(deftest enum-test
  (is (= (s/enum "desc" "asc")
         (schema/make-schema {:definitions {}} {:name "sort"
                                                :in "query"
                                                :enum ["desc","asc"]
                                                :required true}))))

(deftest primitives-test
  (is (= {:id s/Int
          :weight s/Num
          :name s/Str
          :dog? s/Bool
          :timestamp s/Inst
          :unknown s/Any}
         (schema/schemas-for-parameters {} [{:name "id"
                                             :in "path"
                                             :required true
                                             :type "integer"}
                                            {:name "weight"
                                             :in "path"
                                             :required true
                                             :type "number"}
                                            {:name "name"
                                             :in "path"
                                             :required true
                                             :type "string"}
                                            {:name "dog?"
                                             :in "path"
                                             :required true
                                             :type "boolean"}
                                            {:name "timestamp"
                                             :in "path"
                                             :required true
                                             :type "date-time"}
                                            {:name "unknown"
                                             :in "path"
                                             :required true
                                             :type "unknown"}]))))

(deftest default-values-test
  (testing "explaining and printing"
    (is (= '(default Int 123)
           (s/explain (schema/wrap-default {:default 123} s/Int))))
    (is (= '(default Int) (take 2 (s/explain (schema/wrap-default {:default "inf"} s/Int))))))

  (let [schema (schema/schemas-for-parameters {} [{:name "id"
                                                   :in "path"
                                                   :required true
                                                   :type "integer"
                                                   :default 123}
                                                  {:name "name"
                                                   :in "path"
                                                   :required true
                                                   :type "string"
                                                   :default "Gershwin"}
                                                  {:name "dog?"
                                                   :in "path"
                                                   :required true
                                                   :type "boolean"
                                                   :default false}
                                                  {:name "unknown"
                                                   :in "path"
                                                   :type "unknown"
                                                   :default "foo"}])]

    (testing "builds the schemas preserving default information"
      (is (= {:id (st/default s/Int 123)
              :name (st/default s/Str "Gershwin")
              :dog? (st/default s/Bool false)
              (s/optional-key :unknown) (s/maybe (st/default s/Any "foo"))}
             schema)))

    (testing "works on nested params inside the body"
      (let [body-param {:name "Pet"
                        :in "body"
                        :required true
                        :schema {:$ref "#/definitions/Pet"}}
            definitions {:Pet {:type "object"
                               :properties {:name {:type "string"
                                                   :required true}
                                            :tags {:type "array"
                                                   :items {:schema {:$ref "#/definitions/Tag"}}}
                                            :address {:schema {:$ref "#/definitions/Address"}
                                                      :required true}}}
                         :Address {:type "object"
                                   :properties {:city {:type "string"
                                                       :required true
                                                       :default "trondheim"}}}
                         :Tag {:type "object"
                               :properties {:k {:type "string"
                                                :required true
                                                :default "ExampleTag"}} }}
            schema (schema/make-schema {:definitions definitions} body-param)]
        (is (= {:name s/Str
                (s/optional-key :tags) [s/Any]
                :address {:city (st/default s/Str "trondheim")}}
               schema))

        (testing "and coerces data using default values"
          (testing "does nothing if values are present"
            (is (= {:name "Brachiosaurus"
                    :address {:city "stavanger"}}
                   (schema/coerce-data schema
                                       {:name "Brachiosaurus"
                                        :address {:city "stavanger"}}
                                       {:use-defaults? true}))))

          (testing "adds missing values when there are defaults"
            (is (= {:name "Brachiosaurus"
                    :address {:city "trondheim"}}
                   (schema/coerce-data schema
                                       {:name "Brachiosaurus"
                                        :address {:city nil}}
                                       {:use-defaults? true}))))

          (testing "adds missing keys"
            (is (= {:name "Brachiosaurus"
                    :address {:city "trondheim"}}
                   (schema/coerce-data schema
                                       {:name "Brachiosaurus"
                                        :address {}}
                                       {:use-defaults? true}))))

          (testing "removing extra keys"
            (is (= {:name "Brachiosaurus"
                    :address {:city "trondheim"}}
                   (schema/coerce-data schema
                                       {:name "Brachiosaurus"
                                        :extra "key"
                                        :address {}}
                                       {:use-defaults? true}))))

          ;; doesn't work - a limitation of spec-tools?
          #_(testing "works inside arrays"
              (is (= {:name "Brachiosaurus"
                      :address {:city "stavanger"}
                      :tags [{}]}
                     (schema/coerce-data schema
                                         {:name "Brachiosaurus"
                                          :address {:city "stavanger"}
                                          :tags [{:k nil}]}
                                         {:use-defaults? true})))))))))

;; "int-or-string" (s/cond-pre s/Str s/Int)
(deftest int-or-string-test
  (is (= (s/cond-pre s/Str s/Int)
         (schema/make-schema {:definitions {}} {:name "int-or-string"
                                                :in "path"
                                                :required true
                                                :type "string"
                                                :format "int-or-string"}))))

(deftest date-time-test
  (is (= (s/cond-pre s/Str s/Inst)
         (schema/make-schema {:definitions {}} {:name "date-time"
                                                :in "path"
                                                :required true
                                                :type "string"
                                                :format "date-time"}))))
(deftest uuid-test
  (is (= (s/cond-pre s/Str s/Uuid)
         (schema/make-schema {:definitions {}} {:name "uuid"
                                                :in "path"
                                                :required true
                                                :type "string"
                                                :format "uuid"}))))

(deftest uri-test
  (is (= (s/cond-pre s/Str schema/URI)
         (schema/make-schema {:definitions {}} {:name "uri"
                                                :in "path"
                                                :required true
                                                :type "string"
                                                :format "uri"}))))

(deftest arrays-test
  (is (= [s/Str]
         (schema/make-schema {:definitions {}} {:name "tags"
                                                :in "body"
                                                :required true
                                                :type "array"
                                                :items {:type "string"}}))))

(deftest arrays-with-collection-format-test
  (let [make-schema (fn [collection-format]
                      (schema/make-schema {:definitions {}}
                                          {:name "tags"
                                           :in "body"
                                           :required true
                                           :type "array"
                                           :collectionFormat collection-format
                                           :items {:type "string"}}))]
    (testing "csv"
      (is (= "foo,bar" (schema/coerce-data (make-schema "csv") ["foo" "bar"]))))

    (testing "ssv"
      (is (= "foo bar" (schema/coerce-data (make-schema "ssv") ["foo" "bar"]))))

    (testing "tsv"
      (is (= "foo\tbar" (schema/coerce-data (make-schema "tsv") ["foo" "bar"]))))

    (testing "pipes"
      (is (= "foo|bar" (schema/coerce-data (make-schema "pipes") ["foo" "bar"]))))

    (testing "leaves multi alone"
      (is (= ["foo" "bar"] (schema/coerce-data (make-schema "multi") ["foo" "bar"]))))))


(deftest objects-test
  (let [body-param {:name "Pet"
                    :in "body"
                    :required true
                    :schema {:$ref "#/definitions/Pet"}}
        definitions {:Pet {:type "object"
                           :properties {:id {:type "integer"
                                             :required true}
                                        :name {:type "string"
                                               :required true}
                                        :tags {:type "array"
                                               :required true
                                               :items {:type "string"}}}}}]

    (is (= {:id s/Int
            :name s/Str
            :tags [s/Str]}
           (schema/make-schema {:definitions definitions} body-param)))))

(deftest objects-test-with-parameter-ref
  (let [body-param {:name "Pet"
                    :in "body"
                    :required true
                    :schema {:$ref "#/parameters/Pet"}}
        parameters {:Pet {:type "object"
                          :properties {:id {:type "integer"
                                            :required true}
                                       :name {:type "string"
                                              :required true}
                                       :tags {:type "array"
                                              :required true
                                              :items {:type "string"}}}}}]

    (is (= {:id s/Int
            :name s/Str
            :tags [s/Str]}
           (schema/make-schema {:parameters parameters} body-param)))))

(deftest inline-objects-test
  (let [body-param {:name "Pet"
                    :in "body"
                    :required true
                    :schema {:type "object"
                             :additionalProperties {}
                             :required ["id"]
                             :properties {:id {:type "integer"}
                                          :name {:type "string"
                                                 :required true}
                                          :tags {:type "array"
                                                 :required true
                                                 :items {:type "string"}}}}}]

    (is (= {:id s/Int
            :name s/Str
            :tags [s/Str]
            s/Any s/Any}
           (schema/make-schema {} body-param)))))

(deftest optionality-test
  (is (= {(s/optional-key :id) (s/maybe s/Int)}
         (schema/schemas-for-parameters {} [{:name "id"
                                             :in "path"
                                             :required false
                                             :type "integer"}])))

  (is (= {(s/optional-key :id) (s/maybe s/Int)}
         (schema/schemas-for-parameters {} [{:name "id"
                                             :in "path"
                                             :required "false"
                                             :type "integer"}])))

  (let [body-param {:name "pet"
                    :in "body"
                    :required false
                    :schema {:$ref "#/definitions/Pet"}}
        definitions {:Pet {:type "object"
                           :properties {:id {:type "integer"
                                             :required false}
                                        :name {:type "string"
                                               :required true}
                                        :tags {:type "array"
                                               :required false
                                               :items {:type "string"}}}}}]

    (is (= {(s/optional-key :pet)
            (s/maybe {(s/optional-key :id) (s/maybe s/Int)
                      :name s/Str
                      (s/optional-key :tags) [s/Str]})}
           (schema/schemas-for-parameters {:definitions definitions} [body-param]))))

  (let [definitions {:Owner {:type "object"
                             :required ["name"]
                             :properties {:name {:type "string"}}}}
        owner-param (fn [required]
                      {:name "owner"
                       :in "body"
                       :required required
                       :schema {:$ref "#/definitions/Owner"}})]
    (is (= {(s/optional-key :owner) (s/maybe {:name s/Str})}
           (schema/schemas-for-parameters {:definitions definitions} [(owner-param false)])))
    (is (= {:owner {:name s/Str}}
           (schema/schemas-for-parameters {:definitions definitions} [(owner-param true)])))
    (testing "a parameter without its own `required` is optional, whatever its $ref target requires"
      (is (= {(s/optional-key :owner) (s/maybe {:name s/Str})}
             (schema/schemas-for-parameters {:definitions definitions}
                                            [(dissoc (owner-param nil) :required)]))))))

(deftest keys-test
  (testing "default params"
    (is (= {:CamelKey s/Int}
           (schema/schemas-for-parameters
            {}
            [{:name "CamelKey"
              :in "path"
              :required true
              :type "integer"}]))))

  (testing "object with additional properties"
    (let [schema (:Pet (schema/schemas-for-parameters
                        {:definitions
                         {:Pet {:type                 "object"
                                :additionalProperties true
                                :properties           {:CamelBodyKey {:type     "integer"
                                                                      :required true}}}}}
                        [{:name     "Pet"
                          :in       "path"
                          :required true
                          :schema   {:$ref "#/definitions/Pet"}}]))]
      (is (= {:CamelBodyKey s/Int
              s/Any         s/Any} schema))
      (is (s/validate schema {:CamelBodyKey 42
                              :AdditionalDetails {"GoodBoy" true}}))))

  (testing "object with empty properties"
    (is (= {:Pet {}}
           (schema/schemas-for-parameters
            {:definitions
             {:Pet {:type       "object"
                    :properties {}}}}
            [{:name     "Pet"
              :in       "path"
              :required true
              :schema   {:$ref "#/definitions/Pet"}}]))))

  (testing "body params"
    (is (= {:Pet {:CamelBodyKey s/Int}}
           (schema/schemas-for-parameters
            {:definitions
             {:Pet {:type "object"
                    :properties {:CamelBodyKey {:type "integer"
                                                :required true}}}}}
            [{:name "Pet"
              :in "path"
              :required true
              :schema {:$ref "#/definitions/Pet"}}])))))

(deftest coerce-data-test
  (testing "a map that allows no keys drops them all,
            as any map drops the keys it doesn't allow"
    (is (= {} (schema/coerce-data {} {:a 1})))
    (is (= {:m {} :n {:a "x"}}
           (schema/coerce-data {:m {} :n {:a s/Str}}
                               {:m {:x 1} :n {:a "x" :b 1}}))))

  (testing "maps"
    (let [data {:a "1" :b ["1" "2"] :c 3}]
      (is (= {:a 1
              :b [1 2]}
             (schema/coerce-data {:a s/Int :b [s/Int]} data)
             (schema/coerce-data (s/maybe {:a s/Int :b [s/Int]}) data)
             (schema/coerce-data (s/maybe {(s/optional-key :a) (s/maybe s/Int)
                                           (s/optional-key :b) (s/maybe [s/Int])}) data)))))

  (testing "arrays"
    (let [data ["1" "2"]]
      (is (= [1 2]
             (schema/coerce-data [s/Int] data)
             (schema/coerce-data (s/maybe [s/Int]) data)
             (schema/coerce-data (s/maybe [(s/maybe s/Int)]) data)))))

  (testing "anys are identity"
    (let [data ["a" "b"]]
      (is (= data
             (schema/coerce-data s/Any data)
             (schema/coerce-data (s/maybe s/Any) data))))

    (let [data {:a 1}]
      (is (= data
             (schema/coerce-data s/Any data)
             (schema/coerce-data {s/Keyword s/Any} data)))))

  (testing "deeply nested aliasing"
    (let [data {:aCamel {:anotherCamel {:camelsEverywhere 1}}}
          parameter-aliases {[]                        {:a-camel :aCamel}
                             [:a-camel]                {:another-camel :anotherCamel}
                             [:a-camel :another-camel] {:camels-everywhere :camelsEverywhere}}]
      (is (= data
             (schema/coerce-data
               {s/Keyword s/Any}
               {:a-camel {:another-camel {:camels-everywhere 1}}}
               {:parameter-aliases parameter-aliases})))))

  (testing "keywords to strings"
    (is (= "foo" (schema/coerce-data s/Str :foo))))

  (testing "custom coercion matcher"
    (is (= {:bool false} (schema/coerce-data {:bool s/Bool}
                                             {:bool "Test"}))
        "Converts strings to booleans by default")
    (is (thrown-with-msg? Throwable cannot-coerce-pattern
                          (schema/coerce-data {:bool s/Bool}
                                              {:bool "Test"}
                                              {:coercion-matcher (constantly nil)}))
        "Dropping the coercion matcher stops strings->boolean conversion")
    (is (thrown-with-msg? Throwable cannot-coerce-pattern
                          (schema/coerce-data {:bool s/Bool}
                                              {:bool "Test"}
                                              {:coercion-matcher stc/json-coercion-matcher}))
        "Switching to 'schema-tools' coercion matcher stops strings->boolean conversion")
    (let [un-false-value (fn [x] (if (false? x) true x))
          custom-matcher (fn [schema]
                           (when-some [dcm (schema/default-coercion-matcher schema)]
                             (comp un-false-value dcm)))]
      (is (= {:bool true} (schema/coerce-data {:bool s/Bool}
                                              {:bool "Test"}
                                              {:coercion-matcher custom-matcher}))
          "Successfully applies a custom coercion matcher after applying the default one"))))

(deftest recursive-schema-test
  (let [schema (schema/make-schema {:definitions {:A {:type       "object"
                                                      :properties {:b {:$ref "#/definitions/B"}}}
                                                  :B {:type "object"
                                                      :properties {:a {:$ref "#/definitions/A"}}}}}
                                   {:in          "body"
                                    :name        "A"
                                    :description "A -> B -> A -> B"
                                    :required    false
                                    :schema      {:$ref "#/definitions/A"}})]

    (is (= (s/maybe {(s/optional-key :b) (s/maybe {(s/optional-key :a) s/Any})})
           schema))))

(deftest resolve-ref-object-test
  (let [params       {:idParam {:name "id" :in "query"}}
        swagger-spec {:definitions params}
        openapi-spec {:components {:parameters params}}
        #?(:cljs ExceptionInfo) #?(:cljs js/Error)]
    (testing "resolve simple references"
      (is (= {:name "id" :in "query"} (schema/resolve-ref-object {:$ref "#/definitions/idParam"} swagger-spec)))
      (is (= {:name "id" :in "query"} (schema/resolve-ref-object {:$ref "#/components/parameters/idParam"} openapi-spec))))
    (testing "resolve parameters through multiple refs"
      (is (= {:name "id" :in "query"} (schema/resolve-ref-object {:$ref "#/definitions/allId"}
                                                                 {:definitions (assoc params :allId {:$ref "#/definitions/idParam"})})))
      (is (= {:name "id" :in "query"} (schema/resolve-ref-object {:$ref "#/components/parameters/allId"}
                                                                 {:components {:parameters (assoc params :allId {:$ref "#/components/parameters/idParam"})}}))))
    (testing "throws non local references"
      (is (thrown-with-msg? ExceptionInfo #"^Non-local references are not supported yet.*"
                            (schema/resolve-ref-object {:$ref "parameters.json#/definitions/idParam"} swagger-spec)))
      (is (thrown-with-msg? ExceptionInfo #"^Non-local references are not supported yet.*"
                            (schema/resolve-ref-object {:$ref "parameters.json#/components/parameters/idParam"} openapi-spec))))
    (testing "throws on cyclic references"
      (let [cyclic-params {:idParam {:$ref "#/definitions/id"}
                           :id {:$ref "#/definitions/idParam"}}]
        (is (thrown-with-msg? ExceptionInfo #"^Cyclic reference.*"
                              (schema/resolve-ref-object {:$ref "#/definitions/idParam"} {:definitions cyclic-params})))))
    (testing "throws when does not find reference"
      (is (thrown-with-msg? ExceptionInfo #"^Cannot find reference.*" (schema/resolve-ref-object {:$ref "#/definitions/otherParam"} swagger-spec))))
    (testing "decodes JSON Pointer escapes in references"
      (let [schemas {(keyword "time/local-date") {:type "string" :format "date"}
                     (keyword "a~b")             {:type "integer"}
                     (keyword "a~1b")            {:type "boolean"}}
            spec    {:components {:schemas schemas}}]
        (is (= {:type "string" :format "date"}
               (schema/resolve-ref-object {:$ref "#/components/schemas/time~1local-date"} spec)))
        (is (= {:type "integer"}
               (schema/resolve-ref-object {:$ref "#/components/schemas/a~0b"} spec)))
        (is (= {:type "boolean"}
               (schema/resolve-ref-object {:$ref "#/components/schemas/a~01b"} spec)))))))

(def definition
  {:org.chaos-mesh.v1alpha1.NetworkChaos
   {:description "NetworkChaos is the Schema for the networkchaos API"
    :type "object"
    :required ["spec"]
    :properties
    {:spec {:type "object"
            :required ["action" "mode" "selector"]
            :properties
            {:selector {:type "object"
                        :required ["namespaces" "fieldSelectors"]
                        :properties
                        {:namespaces {:type "array"
                                      :items {:type "string"}}
                         :fieldSelectors {:type "object"
                                          :additionalProperties {:type "string"}}
                         :pods {:type "object"
                                :additionalProperties {:type "array"
                                                       :items {:type "string"}}}}}
             :mode {:type "string"
                    :enum ["one"
                           "all"
                           "fixed"
                           "fixed-percent"
                           "random-max-percent"]}
             :duration {:type "string"}
             :action {:type "string"
                      :enum ["netem"
                             "delay"
                             "loss"
                             "duplicate"
                             "corrupt"
                             "partition"
                             "bandwidth"]}}}}}})

(deftest require-nested-objects
  (let [schema (schema/make-schema {:definitions definition}
                                   {:name "body",
                                    :in "body",
                                    :required true,
                                    :schema {:$ref "#/definitions/org.chaos-mesh.v1alpha1.NetworkChaos"}})]
    (is (match? {:spec {:mode any?
                        :action any?
                        :selector {:namespaces any?
                                   :fieldSelectors any?
                                   (s/optional-key :pods) any?}
                        (s/optional-key :duration) any?}}
                schema))))

(deftest objects-with-own-required-keys-test
  (let [object {:type "object"
                :required ["x"]
                :properties {:x {:type "string"}}}]
    (is (= {:req {:x s/Str}
            (s/optional-key :opt) (s/maybe {:x s/Str})
            (s/optional-key :items) [{:x s/Str}]}
           (schema/make-schema
            {}
            {:name "body"
             :in "body"
             :required true
             :schema {:type "object"
                      :required ["req"]
                      :properties {:req object
                                   :opt object
                                   :items {:type "array"
                                           :items object}}}})))))
