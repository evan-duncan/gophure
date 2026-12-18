(ns gophure.server
  "A Gopher server that serves a directory tree. Platform file and socket
  access lives in gophure.impl.server (.clj for the JVM, .cljs for Node)."
  (:require [clojure.string :as str]
            [gophure.gopher :as gopher]
            [gophure.impl.server :as impl]))

(defn- item-type [path]
  (cond (impl/dir? path)                                     \1
        (re-find #"(?i)\.gif$" path)                         \g
        (re-find #"(?i)\.(png|jpe?g|bmp|webp|tiff?)$" path)  \I
        (impl/text? path)                                    \0
        :else                                                \9))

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
  "Paths of dir's listed children, sorted by name."
  [root dir]
  (for [name  (impl/list-dir dir)
        :let  [path (str dir "/" name)]
        :when (and (not (unlisted? path)) (inside root path))]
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

(defn- listing [root dir opts]
  (str/join (for [path (listed-children root dir)]
              (entry-line root path (item-type path) (peek (str/split path #"/")) opts))))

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

(defn- search
  "Everything listed under dir, at any depth, whose name holds every word."
  [root dir words opts]
  ;; ponytail: walks the disk on every search; keep an index of the hole if
  ;; holes get large or searches get frequent.
  (let [words   (map str/lower-case (str/split (str/trim words) #"\s+"))
        matches (fn matches [dir seen]
                  (mapcat (fn [path]
                            (let [real (impl/real-path path)]
                              (concat
                               (when (every? #(str/includes? (str/lower-case (peek (str/split path #"/"))) %) words)
                                 [path])
                               (when (and (impl/dir? path) (not (seen real)))
                                 (matches path (conj seen real))))))
                          (listed-children root dir)))
        found   (matches dir #{(impl/real-path dir)})]
    (str (if (seq found)
           (str/join (for [path found]
                       (entry-line root path (item-type path) (subs path (inc (count dir))) opts)))
           (gopher/menu-line {:type \i :display (str "No matches for: " (str/join " " words))
                              :selector "" :host "error.host" :port 1}))
         ".\r\n")))

(defn- error [msg]
  (str (gopher/menu-line {:type \3 :display msg :selector "" :host "error.host" :port 1})
       ".\r\n"))

(defn- respond
  "What to send for a request line: a string, or {:file path}. Search words
  follow a tab; a directory answers them with a search, a document ignores them."
  [root request {:keys [unlisted-entries-fetchable] :as opts}]
  (let [[selector words] (str/split request #"\t" 2)
        path             (resolve-selector root selector)]
    (cond (or (nil? path)
              (and (unlisted? (requested-path selector)) (not unlisted-entries-fetchable)))
          (error "Not found")

          (not (impl/dir? path))  {:file path}
          (str/blank? words)      (menu root path opts)
          :else                   (search root path words opts))))

(defn start
  "Serve directory `root` over Gopher. `host` and `port` are what menus
  advertise; port 0 picks a free port. `unlisted-entries-fetchable` (default
  true) lets clients fetch dotfiles, gophermaps and gophertags by selector.
  Returns the server: .close it to stop. On the JVM it is a ServerSocket,
  already listening. On Node it is a net.Server: wait for its \"listening\"
  event before reading its port."
  [root {:keys [host port unlisted-entries-fetchable]
         :or   {host "localhost" port gopher/default-port unlisted-entries-fetchable true}}]
  (let [root (or (impl/real-path (str root))
                 (throw (ex-info "No such directory" {:root root})))]
    (impl/listen port (fn [request bound-port]
                        (respond root request {:host                       host
                                               :port                       bound-port
                                               :unlisted-entries-fetchable unlisted-entries-fetchable})))))
