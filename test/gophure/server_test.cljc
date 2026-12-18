(ns gophure.server-test
  (:require [clojure.test :as t :refer [deftest is]]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.server :as server]
            #?@(:clj  [[clojure.java.io :as io]]
                :cljs [["fs" :as fs]
                       ["os" :as os]]))
  #?(:clj (:import (java.nio.file Files)
                   (java.nio.file.attribute FileAttribute))))

(deftest urls
  (is (= {:host "example.org" :port 70 :type \1 :selector ""}
         (gopher/parse-url "gopher://example.org")))
  (is (= {:host "example.org" :port 7070 :type \0 :selector "/a b.txt"}
         (gopher/parse-url "gopher://example.org:7070/0/a%20b.txt")))
  (is (= "gopher://example.org:7070/0/a%20b.txt"
         (gopher/url {:host "example.org" :port 7070 :type \0 :selector "/a b.txt"}))))

(defn- make-root
  "A temp directory holding hello.txt, a binary blob and an empty sub dir."
  []
  #?(:clj  (let [root (str (Files/createTempDirectory "gophure" (make-array FileAttribute 0)))]
             (spit (io/file root "hello.txt") "hi")
             (io/copy (byte-array [0 1 2]) (io/file root "blob"))
             (.mkdir (io/file root "sub"))
             root)
     :cljs (let [root (fs/mkdtempSync (str (os/tmpdir) "/gophure"))]
             (fs/writeFileSync (str root "/hello.txt") "hi")
             (fs/writeFileSync (str root "/blob") (js/Buffer.from #js [0 1 2]))
             (fs/mkdirSync (str root "/sub"))
             root)))

(def ^:private requests
  ["" "/hello.txt" "/sub/../hello.txt\tquery" "/../../../../etc/passwd"])

(defn- check [port [menu hello search escape]]
  (let [item (fn [type name] {:type type :display name :selector (str "/" name)
                              :host "localhost" :port port})]
    (is (= [(item \9 "blob") (item \0 "hello.txt") (item \1 "sub")]
           (gopher/parse-menu menu)))
    (is (= "hi" hello))
    (is (= "hi" search))
    (is (= \3 (:type (first (gopher/parse-menu escape)))))))

(deftest serves-a-directory
  (let [srv (server/start (make-root) {:port 0})]
    #?(:clj
       (try
         (let [port (.getLocalPort srv)]
           (check port (mapv #(String. ^bytes (client/fetch "localhost" port %) "UTF-8")
                             requests)))
         (finally (.close srv)))
       :cljs
       (t/async done
         (.once srv "listening"
                (fn []
                  (let [port (.-port (.address srv))]
                    (-> (js/Promise.all
                         (clj->js (map #(client/fetch "localhost" port %) requests)))
                        (.then #(check port (map str %)))
                        (.catch #(is (nil? %)))
                        (.finally #(do (.close srv) (done)))))))))))

#?(:cljs
   (defmethod t/report [::t/default :end-run-tests] [m]
     (when-not (t/successful? m) (set! (.-exitCode js/process) 1))))

#?(:cljs (set! *main-cli-fn* #(t/run-tests 'gophure.server-test)))
