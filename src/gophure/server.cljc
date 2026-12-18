(ns gophure.server
  "A Gopher server that serves a directory tree. Platform file and socket
  access lives in gophure.impl.server (.clj for the JVM, .cljs for Node)."
  (:require [clojure.string :as str]
            [gophure.gopher :as gopher]
            [gophure.impl.server :as impl]))

(defn- item-type
  "A file's item type: by its extension when that names a kind, else text
  when its start holds no NUL byte, else binary."
  [path]
  (cond (impl/dir? path)                                                 \1
        (re-find #"(?i)\.gif$" path)                                     \g
        (re-find #"(?i)\.(png|jpe?g|bmp|webp|tiff?|svg)$" path)          \I
        (re-find #"(?i)\.x?html?$" path)                                 \h
        (re-find #"(?i)\.(mp3|ogg|oga|opus|flac|wav|m4a|aac|mid)$" path) \s
        (re-find #"(?i)\.(mp4|m4v|mkv|webm|avi|mov|mpe?g|ogv)$" path)   \;
        (re-find #"(?i)\.(pdf|ps|epub|docx?|odt|rtf)$" path)            \d
        (re-find #"(?i)\.hqx$" path)                                     \4
        (re-find #"(?i)\.uue?$" path)                                    \6
        (impl/text? path)                                                \0
        :else                                                            \9))

(defn- inside
  "The real path of p when it exists inside root (following .. and links),
  else nil. Only such paths are entries of the hole."
  [root p]
  (when-let [real (impl/real-path p)]
    (when (or (= real root) (str/starts-with? real (str root "/")))
      real)))

(defn- resolve-selector [root selector]
  (inside root (str root "/" (str/replace selector #"^/+" ""))))

(defn- unlisted?
  "Never shown in a generated listing, glob or search. Judged by the entry's
  own name, so a link is judged by its name, not its target's."
  [path]
  (let [name (or (peek (str/split path #"/")) "")]
    (or (str/starts-with? name ".") (#{"gophermap" "gophertag"} name))))

(defn- requested-path
  "The selector with \".\" and \"..\" resolved by name, as a path from root."
  [selector]
  (str "/" (str/join "/" (reduce (fn [segments s]
                                   (case s
                                     ("" ".") segments
                                     ".."     (if (seq segments) (pop segments) segments)
                                     (conj segments s)))
                                 []
                                 (str/split selector #"/")))))

(defn- listed-children
  "Paths of dir's listed children, sorted by name. A name holding a tab or
  line break is left out: it would break its menu line, and no request line
  could name it."
  [root dir]
  (for [name  (impl/list-dir dir)
        :let  [path (str dir "/" name)]
        :when (and (not (unlisted? path))
                   (not (re-find #"[\t\r\n]" name))
                   (inside root path))]
    path))

(defn- tag
  "A directory's readable name from its gophertag, if it has one."
  [root path]
  (when (impl/dir? path)
    (some-> (inside root (str path "/gophertag")) impl/read-text str/trim not-empty)))

(defn- entry-line [root path type display {:keys [host port]}]
  (gopher/menu-line {:type     type
                     :display  display
                     :selector (subs path (count root))
                     :host     host
                     :port     port}))

(defn- listing
  "One item per listed child, then a search item for the directory itself."
  [root dir opts]
  (str (str/join (for [path (listed-children root dir)]
                   (entry-line root path (item-type path) (peek (str/split path #"/")) opts)))
       (entry-line root dir \7 "Search this directory" opts)))

(defn- glob->regex [glob]
  (re-pattern (str "^"
                   (str/join (for [c glob]
                               (case c
                                 \* ".*"
                                 \? "."
                                 (if (str/includes? "\\^$.|+()[]{}" (str c))
                                   (str "\\" c)
                                   (str c)))))
                   "$")))

(defn- glob [root dir type pattern opts]
  (let [re (glob->regex pattern)]
    (str/join
     (for [path  (listed-children root dir)
           :let  [name (peek (str/split path #"/"))]
           :when (re-matches re name)]
       (entry-line root path
                   (if (= \? type) (item-type path) type)
                   (or (tag root path) name)
                   opts)))))

(defn- gophermap-line
  "One gophermap line as menu lines, following Bucktooth gophermaps.
  `Tdisplay<TAB>selector<TAB>host<TAB>port` is an item: missing fields default
  to this server and a relative selector is relative to `dir`. An item with
  wildcards in its display and no selector is a glob. Any line without a tab
  is info text."
  [root dir {:keys [host port] :as opts} line]
  (if-not (str/includes? line "\t")
    (gopher/menu-line {:type \i :display line :selector "" :host "error.host" :port 1})
    (let [type                   (first line)
          [display selector h p] (str/split (subs line 1) #"\t")
          local?                 (str/blank? h)]
      (if (and local? (str/blank? selector) (re-find #"[*?]" display))
        (glob root dir type display opts)
        (let [selector (if (str/blank? selector) display selector)]
          (gopher/menu-line
           {:type     type
            :display  display
            :selector (if (and local?
                               (not (str/starts-with? selector "/"))
                               (not (str/starts-with? selector "URL:")))
                        (str (subs dir (count root)) "/" selector)
                        selector)
            :host     (if local? host h)
            :port     (cond (not (str/blank? p)) p
                            local?               port
                            :else                gopher/default-port)}))))))

(defn- menu
  "A directory's menu: its gophermap if it has one, else a listing."
  [root dir opts]
  (str (if-let [gophermap (inside root (str dir "/gophermap"))]
         (str/join (map #(gophermap-line root dir opts %)
                        (str/split-lines (impl/read-text gophermap))))
         (listing root dir opts))
       ".\r\n"))

(defn- words-of
  "Lower-cased words, split on whitespace and ASCII punctuation."
  [s]
  (remove str/blank? (str/split (str/lower-case s) #"[\s!-/:-@\[-`{-~]+")))

(defn- edits
  "Edits between a and b: inserts, deletes, substitutions and swaps of
  neighbouring letters (optimal string alignment distance)."
  [a b]
  (loop [i 1, before nil, prev (vec (range (inc (count b))))]
    (if (> i (count a))
      (peek prev)
      (recur (inc i) prev
             (reduce (fn [row j]
                       (let [ai (nth a (dec i))
                             bj (nth b (dec j))
                             d  (min (inc (row (dec j)))
                                     (inc (prev j))
                                     (+ (prev (dec j)) (if (= ai bj) 0 1)))]
                         (conj row (if (and before (> j 1)
                                            (= ai (nth b (- j 2)))
                                            (= (nth a (- i 2)) bj))
                                     (min d (inc (before (- j 2))))
                                     d))))
                     [i]
                     (range 1 (inc (count b))))))))

(defn- hit
  "How well term matches word: exact 4, prefix 3, a typo 2/edits, else 0.
  Terms under four letters allow no typos."
  [max-typos term word]
  (cond (= term word)                                              4
        (str/starts-with? word term)                               3
        (< (count term) 4)                                         0
        (> (abs (- (count term) (count word))) max-typos)          0
        :else (let [e (edits term word)] (if (<= 1 e max-typos) (/ 2 e) 0))))

(defn- score
  "A file's rank for terms, or nil unless every term hits its name or text.
  A name hit weighs 3x the best text hit; repeated text hits add with
  diminishing returns, staying under a name hit."
  [max-typos terms name text]
  (let [name-words (words-of name)
        text-words (frequencies (some-> text words-of))
        term-score (fn [term]
                     (let [in-name (reduce max 0 (map #(hit max-typos term %) name-words))
                           in-text (keep (fn [[w n]]
                                           (let [h (hit max-typos term w)]
                                             (when (pos? h) [h n])))
                                         text-words)
                           best    (reduce max 0 (map first in-text))
                           n       (reduce + (map second in-text))]
                       (+ (* 3 in-name)
                          (if (pos? n) (* best (- 2 (/ 1 n))) 0))))
        scores     (map term-score terms)]
    (when (every? pos? scores)
      (reduce + scores))))

(defn- search
  "Files listed under dir, at any depth, that hold every search word in their
  name or text, fuzzily, best first. See spec/hole-search.allium."
  [root dir words {:keys [max-typos] :as opts}]
  ;; ponytail: walks the hole and reads every text file on each search; keep
  ;; a full-text index (SQLite FTS5 or DuckDB fts) once holes get large.
  (let [terms (words-of words)
        files (fn files [dir seen]
                (mapcat (fn [path]
                          (let [real (impl/real-path path)]
                            (cond (not (impl/dir? path)) [path]
                                  (seen real)            nil
                                  :else                  (files path (conj seen real)))))
                        (listed-children root dir)))
        found (->> (files dir #{(impl/real-path dir)})
                   (keep (fn [path]
                           (let [type (item-type path)
                                 name (peek (str/split path #"/"))]
                             (when-let [s (score max-typos terms name
                                                 (when (#{\0 \h} type) (impl/read-text path)))]
                               {:path path :type type :score s}))))
                   (sort-by :score >))]
    (str (if (seq found)
           (str/join (for [{:keys [path type]} found]
                       (entry-line root path type (subs path (inc (count dir))) opts)))
           (gopher/menu-line {:type \i :display (str "No matches for: " (str/join " " terms))
                              :selector "" :host "error.host" :port 1}))
         ".\r\n")))

(defn- error [msg]
  (str (gopher/menu-line {:type \3 :display msg :selector "" :host "error.host" :port 1})
       ".\r\n"))

(defn- html-escape [s]
  (str/escape s {\& "&amp;" \< "&lt;" \> "&gt;" \" "&quot;" \' "&#39;"}))

(defn- redirect
  "An HTML page sending a client that cannot follow URL: links on to url.
  Only well-known schemes are linked, so a crafted selector cannot make the
  page run script (javascript:, data:)."
  [url]
  (when (re-find #"(?i)^(https?|ftp|gophers?|gemini|mailto):" url)
    (let [url (html-escape url)]
      (str "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\">"
           "<meta http-equiv=\"refresh\" content=\"0;url=" url "\">"
           "<title>Leaving Gopherspace</title></head>\n"
           "<body><p>This link leaves Gopherspace: <a href=\"" url "\">" url "</a></p></body></html>\n"))))

(def ^:private caps
  "What caps.txt tells clients about this server's selectors, served when the
  hole has no caps.txt of its own. The keys' spelling is the format's own."
  (str/join "\r\n" ["CAPS"
                     ""
                     "CapsVersion=1"
                     "ExpireCapsAfter=3600"
                     ""
                     "PathDelimeter=/"
                     "PathIdentity=."
                     "PathParent=.."
                     "PathParentDouble=FALSE"
                     "PathKeepPreDelimeter=FALSE"
                     ""
                     "ServerSoftware=gophure"
                     "ServerDefaultEncoding=utf-8"
                     ""]))

(defn- respond
  "What to send for a request line: {:status s :body string} or
  {:status s :file path}, where status names the outcome for the log. Search
  words follow a tab; a directory answers them with a search, a document
  ignores them. A URL: selector gets a redirect page, and caps.txt, unless the
  hole has one, describes the server."
  [root request {:keys [unlisted-entries-fetchable] :as opts}]
  (let [[selector words] (str/split request #"\t" 2)
        path             (resolve-selector root selector)
        page             (when (str/starts-with? selector "URL:") (redirect (subs selector 4)))]
    (cond page
          {:status "redirect" :body page}

          (and (nil? path) (= "/caps.txt" (requested-path selector)))
          {:status "caps" :body caps}

          (or (nil? path)
              (and (unlisted? (requested-path selector)) (not unlisted-entries-fetchable)))
          {:status "not-found" :body (error "Not found")}

          (not (impl/dir? path))          {:status "file" :file path}
          ;; No search terms is a menu request. That covers a Gopher+
          ;; client's "\t+", "\t!" or "\t$", answered as plain Gopher.
          (empty? (words-of (str words))) {:status "menu" :body (menu root path opts)}
          :else                           {:status "search" :body (search root path words opts)})))

(defn- loggable
  "s quoted, with quotes, backslashes and control characters escaped, so a
  request cannot forge log lines or send escape codes to a terminal."
  [s]
  (str \" (str/replace s #"[\x00-\x1f\x7f\"\\]"
                        (fn [c]
                          (let [hex #?(:clj  (format "%04x" (int (first c)))
                                       :cljs (.padStart (.toString (.charCodeAt c 0) 16) 4 "0"))]
                            (str "\\u" hex))))
       \"))

(defn- answer
  "Answer one connection's request, logging the outcome when log is set. An
  error while answering is logged and answered with an error item, so one bad
  file cannot take the server down."
  [root request remote {:keys [log] :as opts}]
  (let [res (if (keyword? request)
              {:status (name request)}
              (try (respond root request opts)
                   (catch #?(:clj Exception :cljs :default) e
                     {:status (str "error " (loggable (str (ex-message e))))
                      :body   (error "Server error")})))]
    (when log
      (log (str/join " " (cond-> [(impl/now) remote (:status res)]
                           (string? request) (conj (loggable (first (str/split request #"\t" 2))))))))
    (when (or (:body res) (:file res)) res)))

(defn start
  "Serve directory `root` over Gopher. `host` and `port` are what menus
  advertise; port 0 picks a free port. `bind` is the address to listen on
  (default every interface). `unlisted-entries-fetchable` (default true) lets
  clients fetch dotfiles, gophermaps and gophertags by selector. `max-typos`
  (default 1) is how many edits a search word may be from a word in a file's
  name or text and still match it. `max-connections` (default 256) caps
  connections served at once; more are closed unanswered. `user`, when set,
  is who the server becomes once the port is bound, so it can bind port 70 as
  root and then serve as someone else. `log`, when set, is called with one
  line per request: time, client address, outcome and selector (never the
  search words).
  Returns the server; stop it with `stop`. On the JVM it is a ServerSocket,
  already listening. On Node it is a net.Server: wait for its \"listening\"
  event before reading its port."
  [root {:keys [host port bind unlisted-entries-fetchable max-typos max-connections user log]
         :or   {host "localhost" port gopher/default-port unlisted-entries-fetchable true
                max-typos 1 max-connections 256}}]
  (let [root (or (impl/real-path (str root))
                 (throw (ex-info "No such directory" {:root root})))]
    (impl/listen {:port port :bind bind :max-connections max-connections :user user}
                 (fn [request bound-port remote]
                   (answer root request remote {:host                       host
                                                :port                       bound-port
                                                :unlisted-entries-fetchable unlisted-entries-fetchable
                                                :max-typos                  max-typos
                                                :log                        log})))))

(defn stop
  "Stop accepting connections and wait up to grace-ms (default 10 seconds) for
  requests in flight to finish. On Node, returns a Promise."
  ([server] (stop server 10000))
  ([server grace-ms] (impl/stop server grace-ms)))
