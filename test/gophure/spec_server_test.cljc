(ns gophure.spec-server-test
  "Tests propagated from spec/gophure.allium: serving the hole."
  (:require [clojure.test :refer [deftest is testing]]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as gio]
            [gophure.support :as s]))

(defn- item [port type display selector]
  {:type type :display display :selector selector :host "localhost" :port port})

(defn- shape
  "Items reduced to what the spec fixes: info lines by type and text only."
  [items]
  (mapv #(if (= \i (:type %)) [\i (:display %)] %) items))

(defn- not-found? [reply]
  (let [[first-item & more] (gopher/parse-menu reply)]
    (and (= \3 (:type first-item)) (= "Not found" (:display first-item)) (empty? more))))

(defn- check-with [opts requests check]
  (s/with-server opts
    (fn [port] (gio/then (s/replies port requests) #(check port %)))))

(deftest serve-listing
  ;; rule ServeListing, projection Entry.listed_children, derived
  ;; Entry.is_unlisted, MenuItem fields, MenuReply variant
  (check-with {} ["" "/docs" "/links"]
    (fn [port [root docs links]]
      (testing "a directory without a gophermap lists its listed children by name, typed by kind"
        (is (= [(item port \1 "docs" "/docs")
                (item port \9 s/binary-name (str "/" s/binary-name))
                (item port \0 "hello.txt" "/hello.txt")
                (item port \1 "links" "/links")
                (item port \1 "mapped" "/mapped")
                (item port \0 "page.html" "/page.html")
                (item port \I "photo.png" "/photo.png")
                (item port \g "pic.gif" "/pic.gif")
                (item port \1 "portal" "/portal")]
               (gopher/parse-menu root))))
      (testing "nested directories list too"
        (is (= [(item port \1 "deep" "/docs/deep")
                (item port \0 "readme.txt" "/docs/readme.txt")]
               (gopher/parse-menu docs))))
      (testing "a link that leads outside the hole is not an entry, so it is not listed"
        (is (= [] (gopher/parse-menu links)))))))

(deftest serve-gophermap
  ;; rule ServeGophermap, Bucktooth gophermap semantics, Entry.glob_display
  (check-with {} ["/mapped"]
    (fn [port [mapped]]
      (is (= [[\i "Welcome"]
              [\i "# not a comment"]
              (item port \0 "Note" "/mapped/note.txt")
              (item port \1 "Home" "/")
              (item port \h "Link" "URL:http://example.org")
              {:type \0 :display "Elsewhere" :selector "/x" :host "example.org" :port 70}
              {:type \0 :display "Remote" :selector "/y" :host "other.org" :port 70}
              (item port \0 "note.txt" "/mapped/note.txt")
              [\i "*"]
              [\i "."]
              [\i "After the dot"]
              (item port \0 "a.txt" "/mapped/a.txt")
              (item port \0 "b.txt" "/mapped/b.txt")
              (item port \0 "note.txt" "/mapped/note.txt")
              (item port \0 "a.txt" "/mapped/a.txt")
              (item port \0 "b.txt" "/mapped/b.txt")
              (item port \0 "note.txt" "/mapped/note.txt")
              (item port \1 "plain" "/mapped/plain")
              (item port \1 "Nice Sub" "/mapped/sub")]
             (shape (gopher/parse-menu mapped)))
          "items, info lines (no comments, no '*' or '.' lines), then globs"))))

(deftest serve-document
  ;; rule ServeDocument, DocumentReply variant, config default
  (check-with {} ["/hello.txt" "/docs/../hello.txt" "/hello.txt\tignored words" "/.secret"]
    (fn [_ [plain dotted searched secret]]
      (is (= "hello world" plain))
      (is (= "hello world" dotted) "selectors are normalised")
      (is (= "hello world" searched) "search words sent to a document are ignored")
      (is (= "hidden" secret)
          "unlisted_entries_fetchable defaults to true"))))

(deftest reject-unknown-selector
  ;; rule RejectUnknownSelector, ErrorReply variant, @guarantee RepliesStayInsideTheHole
  (check-with {} ["/nope" "/../../../../etc/passwd" "/links/escape"]
    (fn [_ [missing escaped linked]]
      (is (not-found? missing))
      (is (not-found? escaped) "'..' cannot leave the hole")
      (is (not-found? linked) "a link cannot leave the hole"))))

(deftest unlisted-entries-not-fetchable
  ;; config unlisted_entries_fetchable = false; failure cases of the serve rules
  (check-with {:unlisted-entries-fetchable false}
              ["/.secret" "/mapped/.hidden.txt" "/mapped/gophermap" "/mapped/sub/gophertag" "/hello.txt"]
    (fn [_ [secret hidden gophermap gophertag hello]]
      (is (not-found? secret))
      (is (not-found? hidden))
      (is (not-found? gophermap))
      (is (not-found? gophertag))
      (is (= "hello world" hello) "listed entries are unaffected"))))

(deftest answer-search
  ;; rule AnswerSearch; failure cases of ServeListing and ServeGophermap when words are sent
  (check-with {} ["/docs\tgopher" "\tsecret" "/mapped\tnote"]
    (fn [port [docs root mapped]]
      (testing "a search covers everything listed under the directory"
        (is (some #{[\0 "/docs/deep/gopher-notes.txt"]}
                  (map (juxt :type :selector) (gopher/parse-menu docs)))))
      (testing "unlisted entries never appear"
        (is (not-any? #(= "/.secret" (:selector %)) (gopher/parse-menu root))))
      (testing "a directory with a gophermap answers the search, not the gophermap"
        (let [items (gopher/parse-menu mapped)]
          (is (not-any? #(= "Welcome" (:display %)) items))
          (is (some #(= "/mapped/note.txt" (:selector %)) items))
          (is (every? #(= port (:port %)) (remove #(#{\i \3} (:type %)) items))))))))
