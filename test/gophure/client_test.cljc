(ns gophure.client-test
  "gopher:// and gophers:// URLs and fetching over TLS."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as gio]
            [gophure.support :as s]))

(deftest urls
  (testing "gophers:// marks TLS and renders back"
    (is (= {:host "example.org" :port 70 :type \1 :selector "" :tls true}
           (gopher/parse-url "GOPHERS://example.org/")))
    (is (= "gophers://example.org/0/a" (gopher/url {:host "example.org" :port 70 :type \0 :selector "/a" :tls true}))))
  (testing "IPv6 hosts go in brackets"
    (is (= {:host "::1" :port 7070 :type \0 :selector "/a"}
           (gopher/parse-url "gopher://[::1]:7070/0/a")))
    (is (= "gopher://[::1]:7070/0/a" (gopher/url {:host "::1" :port 7070 :type \0 :selector "/a"}))))
  (testing "anything else is refused"
    (is (thrown? #?(:clj Exception :cljs :default) (gopher/parse-url "http://example.org/")))))

(defn- outcome
  "(On Node, a Promise of) the fetched text, or :refused when the fetch fails."
  [url]
  #?(:clj  (try (s/utf8 (client/fetch-url url)) (catch Exception _ :refused))
     :cljs (-> (client/fetch-url url) (.then str) (.catch (constantly :refused)))))

(deftest fetches-over-tls
  (s/with-tls-server true
    (fn [port]
      (-> (outcome (str "gophers://localhost:" port "/0/hello"))
          (gio/then (fn [text]
                      (is (= "hello over tls" text))
                      (s/run-steps {:history []} [(str "gophers://localhost:" port "/1/") "1"])))
          (gio/then (fn [{:keys [outputs]}]
                      (is (str/includes? (second outputs) "hello over tls")
                          "items on the same server as a TLS menu are fetched over TLS")))))))

(deftest refuses-untrusted-certificates
  (s/with-tls-server false
    (fn [port]
      (gio/then (outcome (str "gophers://localhost:" port "/0/hello"))
                (fn [text] (is (= :refused text) "a self-signed certificate is not trusted"))))))
