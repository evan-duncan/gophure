(ns gophure.server-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is]]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.server :as server])
  (:import (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

(deftest urls
  (is (= {:host "example.org" :port 70 :type \1 :selector ""}
         (gopher/parse-url "gopher://example.org")))
  (is (= {:host "example.org" :port 7070 :type \0 :selector "/a b.txt"}
         (gopher/parse-url "gopher://example.org:7070/0/a%20b.txt")))
  (is (= "gopher://example.org:7070/0/a%20b.txt"
         (gopher/url {:host "example.org" :port 7070 :type \0 :selector "/a b.txt"}))))

(deftest serves-a-directory
  (let [root (.toFile (Files/createTempDirectory "gophure" (make-array FileAttribute 0)))
        _    (spit (io/file root "hello.txt") "hi")
        _    (io/copy (byte-array [0 1 2]) (io/file root "blob"))
        _    (.mkdir (io/file root "sub"))
        srv  (server/start root {:port 0})
        port (.getLocalPort srv)
        get  #(String. (client/fetch "localhost" port %) "UTF-8")
        item (fn [type name] {:type type :display name :selector (str "/" name)
                              :host "localhost" :port port})]
    (try
      (is (= [(item \9 "blob") (item \0 "hello.txt") (item \1 "sub")]
             (gopher/parse-menu (get ""))))
      (is (= "hi" (get "/hello.txt")))
      (is (= "hi" (get "/sub/../hello.txt\tquery")))
      (is (= \3 (:type (first (gopher/parse-menu (get "/../../../../etc/passwd"))))))
      (finally (.close srv)))))
