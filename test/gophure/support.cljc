(ns gophure.support
  "Fixtures for the spec tests: a sample hole, a server around it, and
  helpers that run one test body on both the JVM and Node."
  (:require [clojure.string :as str]
            [clojure.test :as t :refer [is]]
            [gophure.browser :as browser]
            [gophure.client :as client]
            [gophure.impl.io :as gio]
            [gophure.server :as server]
            #?@(:clj  [[clojure.java.io :as io]]
                :cljs [["fs" :as fs]
                       ["net" :as net]
                       ["os" :as os]]))
  #?(:clj (:import (java.nio.file Files Paths)
                   (java.nio.file.attribute FileAttribute))))

;; Small file system helpers, one expression per platform.

(defn temp-dir []
  #?(:clj  (str (Files/createTempDirectory "gophure" (make-array FileAttribute 0)))
     :cljs (fs/mkdtempSync (str (os/tmpdir) "/gophure"))))

(defn- mkdirs! [p]
  #?(:clj (.mkdirs (io/file p)) :cljs (fs/mkdirSync p #js {:recursive true})))

(defn write!
  "Write a string or a vector of bytes to path, creating parent directories."
  [p content]
  (mkdirs! (str/replace p #"/[^/]*$" ""))
  #?(:clj  (if (string? content)
             (spit p content)
             (io/copy (byte-array content) (io/file p)))
     :cljs (fs/writeFileSync p (if (string? content) content (js/Buffer.from (clj->js content))))))

(defn- symlink! [link target]
  #?(:clj  (Files/createSymbolicLink (Paths/get link (make-array String 0))
                                     (Paths/get target (make-array String 0))
                                     (make-array FileAttribute 0))
     :cljs (fs/symlinkSync target link)))

(defn file-exists? [p]
  #?(:clj (.exists (io/file p)) :cljs (fs/existsSync p)))

(defn read-bytes [p]
  #?(:clj  (vec (Files/readAllBytes (Paths/get p (make-array String 0))))
     :cljs (vec (js/Array.from (fs/readFileSync p)))))

(defn delete! [p]
  #?(:clj (io/delete-file p true) :cljs (fs/rmSync p #js {:force true})))

(defn utf8 [body]
  #?(:clj (String. ^bytes body "UTF-8") :cljs (str body)))

;; The sample hole.

(def binary-name
  "A binary file at the root. The browser saves it to the working directory,
  so the name is unlikely to clash with anything already there."
  (str "gophure-spec-" (rand-int 1000000000) ".bin"))

(def mapped-gophermap
  (str/join "\n"
            ["Welcome"
             "# not a comment"
             "0Note\tnote.txt"
             "1Home\t/"
             "hLink\tURL:http://example.org"
             "0Elsewhere\t/x\texample.org"
             "0Remote\t/y\tother.org"
             "0note.txt\t"
             "*"
             "."
             "After the dot"
             "0*.txt\t"
             "?*\t"]))

(def portal-gophermap
  (str/join "\n"
            ["7Search docs\t/docs"
             "0Readme\t/docs/readme.txt"
             "hHomepage\tURL:http://example.org"
             "hLocal page\t/page.html"
             (str "9Blob\t/" binary-name)
             "2Phone book\t/cso"]))

(defn make-hole
  "A temp directory holding the sample hole. Returns its path."
  []
  (let [root    (temp-dir)
        outside (str (temp-dir) "/outside.txt")]
    (doseq [[p content] [["hello.txt" "hello world"]
                         [binary-name [0 1 2]]
                         ["pic.gif" [71 73 70 56 57 97 0]]
                         ["photo.png" [137 80 78 71 0]]
                         ["page.html" "<p>hi</p>"]
                         [".secret" "hidden"]
                         ["docs/readme.txt" "read me about gophers"]
                         ["docs/deep/gopher-notes.txt" "notes about burrows"]
                         ["mapped/gophermap" mapped-gophermap]
                         ["mapped/note.txt" "note"]
                         ["mapped/a.txt" "a"]
                         ["mapped/b.txt" "b"]
                         ["mapped/.hidden.txt" "hidden"]
                         ["mapped/sub/gophertag" "Nice Sub"]
                         ["mapped/sub/x.txt" "x"]
                         ["mapped/plain/y.txt" "y"]
                         ["portal/gophermap" portal-gophermap]
                         ;; For ranking: a name hit, repeated text hits, a typo.
                         ["rank/z-tunnels.txt" "nothing here"]
                         ["rank/a.txt" "tunnels tunnels tunnels"]
                         ["rank/m.txt" "one tunels"]
                         ;; One file per kind known by extension, and a name
                         ;; no menu line can hold.
                         ["kinds/song.mp3" [0]]
                         ["kinds/film.webm" [0]]
                         ["kinds/paper.pdf" [0]]
                         ["kinds/drawing.svg" "<svg/>"]
                         ["kinds/old.hqx" "x"]
                         ["kinds/mail.uue" "x"]
                         ["kinds/tab\tname.txt" "x"]]]
      (write! (str root "/" p) content))
    (write! outside "outside the hole")
    (mkdirs! (str root "/links"))
    (symlink! (str root "/links/escape") outside)
    (symlink! (str root "/links/visible") (str root "/.secret"))
    (symlink! (str root "/links/.alias") (str root "/hello.txt"))
    root))

;; Running against a live server. On Node each of these returns an async test
;; block, so call it last in a deftest.

(defn with-server*
  "Serve the sample hole, fresh unless opts has :root, with server `opts`,
  call (f port server), and
  close the server once f is done. f may return a Promise on Node."
  [opts f]
  (let [srv (server/start (or (:root opts) (make-hole)) (merge {:port 0} opts))]
    #?(:clj  (try (f (.getLocalPort srv) srv) (finally (.close srv)))
       :cljs (t/async done
               (.once srv "listening"
                      #(-> (gio/then nil (fn [_] (f (.-port (.address srv)) srv)))
                           (.catch (fn [e] (is (nil? e))))
                           (.finally (fn [] (.close srv) (done)))))))))

(defn with-server
  "with-server* for an f that needs only the port."
  [opts f]
  (with-server* opts (fn [port _] (f port))))

(defn sleep
  "Wait ms. Returns (on Node, a Promise of) nil."
  [ms]
  #?(:clj  (Thread/sleep (long ms))
     :cljs (js/Promise. (fn [resolve] (js/setTimeout resolve ms)))))

(defn slow-request
  "Connect at once, send selector after delay-ms, and read the reply, without
  waiting for it. Returns a future (on Node, a Promise) of the reply as a
  string, or \"\" when the server closes the connection without one."
  [port selector delay-ms]
  #?(:clj  (future
             (try (with-open [sock (java.net.Socket. "localhost" (int port))]
                    (Thread/sleep (long delay-ms))
                    (.write (.getOutputStream sock) (.getBytes (str selector "\r\n") "UTF-8"))
                    (slurp (.getInputStream sock)))
                  (catch Exception _ "")))
     :cljs (js/Promise.
            (fn [resolve]
              (let [chunks #js []
                    sock   (net/connect port "localhost")]
                (.on sock "connect" #(js/setTimeout (fn [] (.write sock (str selector "\r\n"))) delay-ms))
                (.on sock "data" #(.push chunks %))
                (.on sock "close" #(resolve (str (js/Buffer.concat chunks))))
                (.on sock "error" (fn [_])))))))

(defn await-reply
  "The reply a slow-request gives. Returns (on Node, a Promise of) it."
  [pending]
  #?(:clj @pending :cljs pending))

(defn replies
  "Send each request to the server on port. Returns (on Node, a Promise of) the
  replies as strings, in request order."
  [port requests]
  (let [fetch #(client/fetch "localhost" port %)]
    #?(:clj  (mapv #(utf8 (fetch %)) requests)
       :cljs (.then (js/Promise.all (clj->js (map fetch requests))) #(mapv str %)))))

;; Running browser steps and capturing what they print.

(defn capture
  "Call (f), which may return a Promise on Node, and pass its result and
  everything it printed to (k result printed)."
  [f k]
  #?(:clj  (let [w      (java.io.StringWriter.)
                 result (binding [*out* w] (f))]
             (k result (str w)))
     :cljs (let [buf (atom "")
                 old *print-fn*]
             (set! *print-fn* #(swap! buf str %))
             (-> (gio/then nil (fn [_] (f)))
                 (.finally #(set! *print-fn* old))
                 (.then #(k % @buf))))))

(defn run-steps
  "Feed lines to browser/step in order, from state. Returns (on Node, a
  Promise of) {:state s :outputs [...]} with one output per line: what it
  printed, or \"Error: <message>\" when it failed. A failure keeps the state,
  as the prompt loop does."
  [state lines]
  (reduce (fn [acc line]
            (gio/then acc
                      (fn [{:keys [state outputs]}]
                        (let [step #(capture (fn [] (browser/step state line))
                                             (fn [s out] {:state s :outputs (conj outputs out)}))
                              fail #(do {:state   state
                                         :outputs (conj outputs (str "Error: " (ex-message %)))})]
                          #?(:clj  (try (step) (catch Exception e (fail e)))
                             :cljs (.catch (step) fail))))))
          {:state state :outputs []}
          lines))

(defn menu-of
  "The menu on screen for a browser state."
  [state]
  (peek (:history state)))
