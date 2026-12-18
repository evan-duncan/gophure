(ns gophure.spec-browser-test
  "Tests propagated from spec/gophure.allium: browsing and fetching."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [gophure.browser :as browser]
            [gophure.core :as core]
            [gophure.impl.io :as gio]
            [gophure.support :as s]))

(defn- url [port path]
  (str "gopher://localhost:" port path))

(deftest browse-the-portal
  ;; rules StartBrowsing, OpenStart, OpenMenu, SearchNeedsWords, GoBack,
  ;; NothingToGoBackTo, ShowText, ShowExternalUrl, RejectUnsupportedItem,
  ;; SaveDownload, RefuseOverwrite; invariant DownloadsNeverOverwrite;
  ;; surface Browser exposes items and messages
  (is (not (s/file-exists? s/binary-name)) "the download target must not exist yet")
  (s/with-server {}
    (fn [port]
      (-> (s/run-steps {:history []}
                       [(url port "/1/portal") "1" "1 gopher" "b" "b" "2" "3" "4" "6" "5" "5"])
          (gio/then
           (fn [{:keys [outputs]}]
             (let [[start needs-words searched back nothing readme
                    homepage local unsupported saved refused] outputs]
               (testing "the start URL opens a menu"
                 (is (str/includes? start "Search docs")))
               (testing "a search item without words asks for words"
                 (is (str/includes? needs-words "words")))
               (testing "a search item with words opens the results as a menu"
                 (is (str/includes? searched "gopher-notes.txt")))
               (testing "back returns to the previous menu"
                 (is (str/includes? back "Search docs")))
               (testing "back from the first menu says there is nothing to go back to"
                 (is (str/includes? nothing "Nothing to go back to")))
               (testing "text shows on screen"
                 (is (str/includes? readme "read me about gophers")))
               (testing "a URL: link shows the URL without fetching it"
                 (is (str/includes? homepage "http://example.org")))
               (testing "an html item that is not a URL shows as text"
                 (is (str/includes? local "<p>hi</p>")))
               (testing "an unsupported type says so"
                 (is (str/includes? unsupported "Unsupported")))
               (testing "a binary item is saved to the working directory"
                 (is (str/includes? saved "Saved"))
                 (is (= [0 1 2] (s/read-bytes s/binary-name))))
               (testing "saving never overwrites an existing file"
                 (is (str/includes? refused "already exists"))
                 (is (= [0 1 2] (s/read-bytes s/binary-name)))))))
          (gio/then (fn [_] (s/delete! s/binary-name)))))))

(deftest history-follows-menus
  ;; Session.current and MenuVisit.previous as the browser's history;
  ;; rules EnterUrl, OpenMenu (failure: text does not open a menu), GoBack, Quit
  (s/with-server {}
    (fn [port]
      (-> (s/run-steps {:history []} [(url port "/1/portal")
                                                 (str/replace (url port "/1/docs") "gopher" "GOPHER")
                                                 "2" "b"])
          (gio/then
           (fn [{:keys [state]}]
             (is (= 1 (count (:history state))) "an upper-case URL opened a menu; text did not add one; back removed one")
             (is (= "Search docs" (:display (first (s/menu-of state)))))
             (s/capture #(browser/step state "q") (fn [result _] result))))
          (gio/then
           (fn [after-quit]
             (is (nil? after-quit) "quitting ends the session")))))))

(deftest fetch-once
  ;; rule FetchOnce; surface CommandLine
  (s/with-server {}
    (fn [port]
      (-> (s/capture #(core/-main "get" (url port "/1/")) (fn [_ out] out))
          (gio/then
           (fn [menu]
             (is (str/includes? menu (url port "/0/hello.txt"))
                 "menus print each item with its URL")
             (s/capture #(core/-main "get" (url port "/0/hello.txt")) (fn [_ out] out))))
          (gio/then
           (fn [text]
             (is (str/includes? text "hello world") "text prints as text")))))))

#?(:clj
   (deftest prompt-loop-keeps-and-ends-the-session
     ;; @guarantee FailedFetchesKeepTheSession; Quit and the ended state
     ;; (no further input is handled); the start URL and URL entry. JVM only:
     ;; on Node the prompt loop reads process.stdin, which a test cannot feed.
     (s/with-server {}
       (fn [port]
         (let [input (str (url port "/1/docs") "\nq\n" (url port "/1/portal") "\n")
               out   (with-out-str
                       (binding [*in* (java.io.BufferedReader. (java.io.StringReader. input))]
                         (browser/browse "gopher://localhost:1/")))]
           (is (str/includes? out "Error:") "a failed start fetch is reported")
           (is (str/includes? out "readme.txt") "the session continues after the failure")
           (is (not (str/includes? out "Search docs")) "nothing after q is handled"))))))

(deftest serve-command-line
  ;; config max_typos from the serve command; not otherwise in the spec
  (let [serve-args #'core/serve-args]
    (is (= {:positional ["dir" "7070"] :hide? true :max-typos 2}
           (serve-args ["dir" "--max-typos" "2" "7070" "--hide-unlisted"])))
    (is (= {:positional ["dir"]} (serve-args ["dir"])))
    (is (str/includes? (with-out-str (core/-main "serve" "dir" "--max-typos" "lots"))
                       "--max-typos needs a whole number"))))
