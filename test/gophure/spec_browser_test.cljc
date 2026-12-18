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
  ;; SaveDownload, RefuseOverwrite; invariant DownloadNamesAreUnique;
  ;; surface Browser exposes items and messages
  (is (not (s/file-exists? s/binary-name)) "the download target must not exist yet")
  (s/with-server {}
    (fn [port]
      (-> (s/run-steps {:history []}
                       [(url port "/1/portal") "1" "1 gopher" "b" "b" "2" "3" "4" "9" "5" "5"])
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
                 (is (str/includes? unsupported "Unsupported item type: X")))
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

(deftest browser-commands
  ;; rules ShowSessionCommand, OpenMirror, ShowUrl, Reload, AddBookmark,
  ;; ShowBookmarks, SaveItem, RefuseSaveOverwrite; MenuItem.tls
  (let [copy      (str "gophure-spec-copy-" (rand-int 1000000000) ".txt")
        bookmarks (str (s/temp-dir) "/bookmarks")]
    (s/with-server {}
      (fn [port]
        (-> (s/run-steps {:history [] :bookmarks bookmarks}
                         [(url port "/1/portal") "6" "7" "8" "11" "u" "a" "a" "m" "1" "r"
                          (str "s 2 " copy) (str "s 2 " copy) (str "s! 2 " copy)
                          "1 gopher" "u" "r" "a" "m"])
            (gio/then
             (fn [{:keys [state outputs]}]
               (let [[_ cso telnet tn3270 mirror shown-url bookmarked again bookmarks-menu
                      from-bookmark reloaded saved refused replaced
                      _ search-url search-reloaded _ two-bookmarks] outputs]
                 (testing "sessions on other protocols say how to start them"
                   (is (str/includes? cso "CSO phone book at localhost"))
                   (is (str/includes? telnet "telnet chat.example.org 23"))
                   (is (str/includes? telnet "Log in as: guest"))
                   (is (str/includes? tn3270 "tn3270 ibm.example.org 23")))
                 (testing "a + item opens as the item before it"
                   (is (str/includes? mirror "notes about burrows")))
                 (testing "u shows the menu's URL, with search words after %09"
                   (is (= (url port "/1/portal") (str/trim shown-url)))
                   (is (str/includes? search-url (url port "/7/docs%09gopher"))))
                 (testing "a bookmarks the menu once; m shows the bookmarks as a menu"
                   (is (str/includes? bookmarked "Bookmarked"))
                   (is (str/includes? again "Already bookmarked"))
                   (is (str/includes? bookmarks-menu (url port "/1/portal")))
                   (is (str/includes? from-bookmark "Search docs") "a bookmark opens")
                   (is (= 2 (count (re-seq #"\[[17]\]" two-bookmarks))) "a search bookmarks with its words"))
                 (testing "r reloads the menu in place"
                   (is (str/includes? reloaded "Search docs"))
                   (is (str/includes? search-reloaded "gopher-notes.txt")))
                 (testing "s saves any item under a chosen name, never overwriting; s! overwrites"
                   (is (str/includes? saved (str "Saved " copy)))
                   (is (str/includes? refused "already exists"))
                   (is (str/includes? replaced (str "Saved " copy)))
                   (is (= "read me about gophers" (apply str (map char (s/read-bytes copy))))))
                 (is (= 5 (count (:history state))) "start, bookmarks, bookmark, search, bookmarks"))))
            (gio/then (fn [_] (s/delete! copy))))))))
