(ns gophure.operations-test
  "Running a server: logging, the connection cap, stopping, bad files. Not in
  the spec, which leaves resource limits and operations out."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [gophure.core :as core]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as gio]
            [gophure.server :as server]
            [gophure.support :as s]
            #?@(:clj  [[clojure.java.io :as io]]
                :cljs [["fs" :as fs]])))

(defn- logged
  "Server opts that collect log lines into the atom `lines`."
  [lines]
  {:log #(swap! lines conj %)})

(defn- line-for [lines status]
  (some #(when (str/includes? % (str " " status)) %) @lines))

(deftest logs-each-request
  (let [lines (atom [])]
    (s/with-server (logged lines)
      (fn [port]
        (gio/then (s/replies port ["/hello.txt" "/nope" "/docs\tsecret words" "/a\u001bb\"" "/docs" "URL:https://example.org"])
                  (fn [_]
                    (is (re-find #"^\d{4}-\d\d-\d\dT\S+ \S+ file \"/hello.txt\"$" (line-for lines "file"))
                        "time, client address, outcome and selector")
                    (is (line-for lines "not-found \"/nope\""))
                    (is (line-for lines "menu \"/docs\""))
                    (is (line-for lines "redirect \"URL:https://example.org\""))
                    (testing "search words are never logged"
                      (is (line-for lines "search \"/docs\""))
                      (is (not-any? #(str/includes? % "secret") @lines)))
                    (testing "control characters and quotes are escaped"
                      (is (line-for lines "not-found \"/a\\u001bb\\u0022\"")))))))))

(deftest caps-connections
  (let [lines (atom [])]
    (s/with-server (merge (logged lines) {:max-connections 1})
      (fn [port]
        (let [first-request (s/slow-request port "/hello.txt" 500)]
          (-> (s/sleep 150)
              (gio/then (fn [_] (s/await-reply (s/slow-request port "/hello.txt" 0))))
              (gio/then (fn [second-reply]
                          (is (= "" second-reply) "a connection over the cap is closed unanswered")
                          (s/await-reply first-request)))
              (gio/then (fn [first-reply]
                          (is (= "hello world" first-reply) "connections within the cap are served")
                          (is (line-for lines "busy"))))))))))

(deftest stop-lets-requests-finish
  (s/with-server* {}
    (fn [port srv]
      (let [in-flight (s/slow-request port "/hello.txt" 300)]
        (-> (s/sleep 100)
            (gio/then (fn [_] (server/stop srv 5000)))
            (gio/then (fn [_] (s/await-reply in-flight)))
            (gio/then (fn [reply]
                        (is (= "hello world" reply) "a request in flight is answered")
                        (s/await-reply (s/slow-request port "/hello.txt" 0))))
            (gio/then (fn [reply]
                        (is (= "" reply) "new connections are refused"))))))))

(defn- lock! [p]
  #?(:clj (.setReadable (io/file p) false false) :cljs (fs/chmodSync p 0)))

(deftest a-bad-file-does-not-stop-the-server
  ;; An unreadable file makes its directory's listing fail. Running as root
  ;; reads it anyway, so there this checks little.
  (let [lines (atom [])
        root  (s/make-hole)]
    (s/write! (str root "/docs/locked.txt") "x")
    (lock! (str root "/docs/locked.txt"))
    (s/with-server (merge (logged lines) {:root root})
      (fn [port]
        (gio/then (s/replies port ["/docs" "/hello.txt"])
                  (fn [[docs hello]]
                    (is (= [[\3 "Server error"]] (map (juxt :type :display) (gopher/parse-menu docs))))
                    (is (line-for lines "error"))
                    (is (= "hello world" hello) "the server keeps serving")))))))

(deftest serve-command-line
  ;; serve's options; config max_typos from the command line
  (let [serve-args #'core/serve-args]
    (is (= {:positional ["dir" "7070"] :hide? true :max-typos 2 :bind "127.0.0.1"
            :user "gopher" :max-connections 10}
           (serve-args ["dir" "--max-typos" "2" "7070" "--hide-unlisted" "--bind" "127.0.0.1"
                        "--user" "gopher" "--max-connections" "10"])))
    (is (= {:positional ["dir"]} (serve-args ["dir"])))
    (is (= {:error "Bad or missing value for --max-typos."} (serve-args ["--max-typos" "lots"])))
    (is (= {:error "Bad or missing value for --max-connections."} (serve-args ["--max-connections" "0"])))
    (is (= {:error "Bad or missing value for --user."} (serve-args ["--user"])))
    (is (= {:error "Unknown option --nope."} (serve-args ["--nope"])))
    (is (str/includes? (with-out-str (core/-main "serve" "dir" "--max-typos" "lots"))
                       "Bad or missing value for --max-typos."))))
