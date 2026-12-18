(ns gophure.spec-server-test
  "Tests propagated from spec/gophure.allium: serving the hole."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [gophure.client :as client]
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
                (item port \1 "kinds" "/kinds")
                (item port \1 "links" "/links")
                (item port \1 "mapped" "/mapped")
                (item port \h "page.html" "/page.html")
                (item port \I "photo.png" "/photo.png")
                (item port \g "pic.gif" "/pic.gif")
                (item port \1 "portal" "/portal")
                (item port \1 "rank" "/rank")
                (item port \7 "Search this directory" "")]
               (gopher/parse-menu root))))
      (testing "nested directories list too"
        (is (= [(item port \1 "deep" "/docs/deep")
                (item port \0 "readme.txt" "/docs/readme.txt")
                (item port \7 "Search this directory" "/docs")]
               (gopher/parse-menu docs))))
      (testing "links are listed by their own name; one leading outside the hole is not an entry"
        (is (= [(item port \0 "visible" "/links/visible")
                (item port \7 "Search this directory" "/links")]
               (gopher/parse-menu links))))
      (testing "a listing ends with a search item for the directory itself"
        (is (= \7 (:type (last (gopher/parse-menu docs)))))))))

(deftest listing-types-by-extension
  ;; ServeListing @guidance: kind from the extension; listed_children leaves
  ;; out names with a tab or line break
  (check-with {} ["/kinds"]
    (fn [port [kinds]]
      (is (= [(item port \I "drawing.svg" "/kinds/drawing.svg")
              (item port \; "film.webm" "/kinds/film.webm")
              (item port \6 "mail.uue" "/kinds/mail.uue")
              (item port \4 "old.hqx" "/kinds/old.hqx")
              (item port \d "paper.pdf" "/kinds/paper.pdf")
              (item port \s "song.mp3" "/kinds/song.mp3")
              (item port \7 "Search this directory" "/kinds")]
             (gopher/parse-menu kinds))))))

(deftest serve-caps
  ;; rule ServeCaps
  (check-with {} ["caps.txt" "/caps.txt"]
    (fn [_ [bare slashed]]
      (is (str/starts-with? bare "CAPS\r\n"))
      (is (str/includes? bare "PathDelimeter=/"))
      (is (= bare slashed) "a leading slash is optional"))))

(deftest serve-own-caps
  ;; rule ServeCaps, failure case: the hole has a caps.txt
  (let [root (s/make-hole)]
    (s/write! (str root "/caps.txt") "CAPS\nmine")
    (check-with {:root root} ["caps.txt"]
      (fn [_ [own]]
        (is (= "CAPS\nmine" own) "the hole's own caps.txt wins")))))

(deftest gopher-plus-requests-get-plain-gopher
  ;; no_terms(words): a Gopher+ marker is not a search
  (check-with {} ["/docs" "/docs\t+" "/docs\t$" "/docs\t!" "/docs\tburrows\t+"]
    (fn [_ [plain plus dollar bang search]]
      (is (= plain plus dollar bang) "answered as the plain menu")
      (is (= ["/docs/deep/gopher-notes.txt"] (mapv :selector (gopher/parse-menu search)))
          "words before the marker still search"))))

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

(deftest redirect-url
  ;; rule RedirectUrl, RedirectReply variant; failure cases: unsafe schemes
  (check-with {} ["URL:https://example.org/a?b=1&c=\"x\"" "URL:javascript:alert(1)" "URL:data:text/html,hi"]
    (fn [_ [page script data]]
      (testing "a URL: selector gets an HTML page that redirects and links to the URL, escaped"
        (is (str/includes? page "<!DOCTYPE html>"))
        (is (str/includes? page "content=\"0;url=https://example.org/a?b=1&amp;c=&quot;x&quot;\""))
        (is (str/includes? page "href=\"https://example.org/a?b=1&amp;c=&quot;x&quot;\"")))
      (testing "schemes that could run script are not redirected"
        (is (not-found? script))
        (is (not-found? data))))))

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
              ["/.secret" "/mapped/.hidden.txt" "/mapped/gophermap" "/mapped/sub/gophertag" "/hello.txt"
               "/mapped/sub/../.hidden.txt" "/links/visible" "/links/.alias" "/docs/.."]
    (fn [_ [secret hidden gophermap gophertag hello dotted visible alias up]]
      (is (not-found? secret))
      (is (not-found? hidden))
      (is (not-found? gophermap))
      (is (not-found? gophertag))
      (is (= "hello world" hello) "listed entries are unaffected")
      (is (not-found? dotted) "'..' cannot reach an unlisted entry")
      (testing "an entry is judged by its own name, not a link target's"
        (is (= "hidden" visible))
        (is (not-found? alias)))
      (is (str/includes? up "hello.txt") "'..' to the root is not unlisted"))))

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

(defn- reply-or-nothing
  "The reply to selector as a string, or \"\" when the server closes the
  connection without one."
  [port selector]
  #?(:clj  (try (s/utf8 (client/fetch "localhost" port selector)) (catch Exception _ ""))
     :cljs (-> (client/fetch "localhost" port selector) (.then str) (.catch (constantly "")))))

(deftest refuses-overlong-requests
  ;; Not in the spec: the 1 KiB request-line cap. A long selector is looked up
  ;; whole; a longer one is refused, never cut short and looked up.
  (s/with-server {}
    (fn [port]
      (-> (reply-or-nothing port (apply str (repeat 500 "/a")))
          (gio/then (fn [reply]
                      (is (not-found? reply) "1000 bytes is looked up whole")
                      (reply-or-nothing port (str "/hello.txt" (apply str (repeat 1100 "/"))))))
          (gio/then (fn [reply]
                      (is (= "" reply) "over 1 KiB gets no reply, not hello.txt")))))))

(defn- found [reply]
  (mapv :selector (gopher/parse-menu reply)))

(deftest hole-search
  ;; hole-search.allium: Search.matches, ranked, results; config max_typos;
  ;; invariants MatchesAreListed, EveryMatchIsRanked, ResultsNeverEmpty
  (check-with {} ["/docs\tburrows" "/docs\tburows" "/docs\tgopehr notes" "/docs\tburr"
                  "/docs\tmee" "/docs\tdeep" "/rank\ttunnels" "/docs\tBURROWS!"]
    (fn [port [content typo swapped prefix short dir ranked loud]]
      (testing "text documents match by content"
        (is (= ["/docs/deep/gopher-notes.txt"] (found content))))
      (testing "a term within max_typos edits matches, a swap of neighbours counting as one"
        (is (= ["/docs/deep/gopher-notes.txt"] (found typo)))
        (is (= ["/docs/deep/gopher-notes.txt"] (found swapped))))
      (testing "a term matches the start of a word"
        (is (= ["/docs/deep/gopher-notes.txt"] (found prefix))))
      (testing "terms under four letters allow no typos"
        (is (= [[\i "No matches for: mee"]]
               (map (juxt :type :display) (gopher/parse-menu short)))))
      (testing "directories are searched through, never matched"
        (is (= [\i] (map :type (gopher/parse-menu dir)))))
      (testing "best first: a name hit, then an exact text hit, then a typo"
        (is (= ["/rank/z-tunnels.txt" "/rank/a.txt" "/rank/m.txt"] (found ranked)))
        (is (= [(item port \0 "z-tunnels.txt" "/rank/z-tunnels.txt")
                (item port \0 "a.txt" "/rank/a.txt")
                (item port \0 "m.txt" "/rank/m.txt")]
               (gopher/parse-menu ranked))
            "results read as a listing"))
      (testing "case and punctuation in the words are ignored"
        (is (= ["/docs/deep/gopher-notes.txt"] (found loud)))))))

(deftest hole-search-html
  ;; Search.matches: html documents are searched by their text
  (check-with {} ["\thi"]
    (fn [_ [found-html]]
      (is (some #{"/page.html"} (found found-html))))))

(deftest hole-search-max-typos
  ;; config max_typos = 0
  (check-with {:max-typos 0} ["/docs\tburows" "/docs\tburrows"]
    (fn [_ [typo exact]]
      (is (= [\i] (map :type (gopher/parse-menu typo))))
      (is (= ["/docs/deep/gopher-notes.txt"] (found exact))))))
