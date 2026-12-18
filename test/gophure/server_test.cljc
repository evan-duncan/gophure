(ns gophure.server-test
  (:require [clojure.test :as t :refer [deftest is]]
            [gophure.browser :as browser]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as gio]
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

(deftest menu-lines-without-tabs-are-info
  (is (= [{:type \i :display "0broken" :selector "" :host nil :port nil}]
         (gopher/parse-menu "0broken\r\n.\r\n"))))

(deftest text-replies
  (is (= "a\r\n.b\r\n" (gopher/text "a\r\n..b\r\n.\r\n")) "the \".\" line goes and \"..\" is undone")
  (is (= "" (gopher/text ".\r\n")) "an empty document")
  (is (= "..raw\n" (gopher/text "..raw\n")) "text without the \".\" line is left as-is"))

(def ^:private gophermap
  (str "Welcome\r\n"
       "0Note\tnote.txt\n"
       "1Home\t/\n"
       "hLink\tURL:http://example.org\n"
       "0Elsewhere\t/x\texample.org\n"))

(defn- make-root
  "A temp directory holding hello.txt, a binary blob and a sub dir with a
  gophermap and note.txt."
  []
  #?(:clj  (let [root (str (Files/createTempDirectory "gophure" (make-array FileAttribute 0)))]
             (spit (io/file root "hello.txt") "hi")
             (io/copy (byte-array [0 1 2]) (io/file root "blob"))
             (.mkdir (io/file root "sub"))
             (spit (io/file root "sub/gophermap") gophermap)
             (spit (io/file root "sub/note.txt") "note")
             root)
     :cljs (let [root (fs/mkdtempSync (str (os/tmpdir) "/gophure"))]
             (fs/writeFileSync (str root "/hello.txt") "hi")
             (fs/writeFileSync (str root "/blob") (js/Buffer.from #js [0 1 2]))
             (fs/mkdirSync (str root "/sub"))
             (fs/writeFileSync (str root "/sub/gophermap") gophermap)
             (fs/writeFileSync (str root "/sub/note.txt") "note")
             root)))

(def ^:private requests
  ["" "/hello.txt" "/sub/../hello.txt\tquery" "/../../../../etc/passwd" "/sub"])

(defn- check [port [menu hello search escape sub]]
  (let [item (fn [type name] {:type type :display name :selector (str "/" name)
                              :host "localhost" :port port})]
    (is (= [(item \9 "blob") (item \0 "hello.txt") (item \1 "sub")
            {:type \7 :display "Search this directory" :selector "" :host "localhost" :port port}]
           (gopher/parse-menu menu)))
    (is (= "hi" hello))
    (is (= "hi" search))
    (is (= \3 (:type (first (gopher/parse-menu escape)))))
    (is (= [{:type \i :display "Welcome" :selector "" :host "error.host" :port 1}
            (assoc (item \0 "sub/note.txt") :display "Note")
            (assoc (item \1 "") :display "Home")
            (assoc (item \h "") :display "Link" :selector "URL:http://example.org")
            {:type \0 :display "Elsewhere" :selector "/x" :host "example.org" :port 70}]
           (gopher/parse-menu sub))
        "gophermap: info, relative, absolute, URL and remote items")))

(defn- with-server
  "Serve a fresh root, call (f port), and stop the server once f is done. On
  Node, f may return a Promise and the test is async."
  [f]
  (let [srv (server/start (make-root) {:port 0})]
    #?(:clj  (try (f (.getLocalPort srv)) (finally (.close srv)))
       :cljs (t/async done
               (.once srv "listening"
                      #(-> (gio/then nil (fn [_] (f (.-port (.address srv)))))
                           (.catch (fn [e] (is (nil? e))))
                           (.finally (fn [] (.close srv) (done)))))))))

(deftest serves-a-directory
  (with-server
    (fn [port]
      (let [fetch #(client/fetch "localhost" port %)]
        #?(:clj  (check port (mapv #(String. ^bytes (fetch %) "UTF-8") requests))
           :cljs (.then (js/Promise.all (clj->js (map fetch requests)))
                        #(check port (map str %))))))))

(deftest browses-a-directory
  (with-server
    (fn [port]
      (let [depth #(count (:history %))]
        (-> (browser/step {:history []} (str "gopher://localhost:" port "/1/"))
            (gio/then (fn [s]
                       (is (= 1 (depth s)))
                       (is (= ["blob" "hello.txt" "sub" "Search this directory"] (map :display (:items (peek (:history s))))))
                       (browser/step s "2")))
            (gio/then (fn [s]
                       (is (= 1 (depth s)) "text does not change the menu")
                       (browser/step s "3")))
            (gio/then (fn [s]
                       (is (= 2 (depth s)))
                       (is (= "Welcome" (:display (first (:items (peek (:history s)))))))
                       (browser/step s "b")))
            (gio/then (fn [s]
                       (is (= 1 (depth s)))
                       (is (nil? (browser/step s "q"))))))))))
