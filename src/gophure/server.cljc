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

(defn- resolve-selector
  "Map a selector to a path under root, or nil when it is missing or would
  escape root (via .. or a symlink)."
  [root selector]
  (when-let [real (impl/real-path (str root "/" (str/replace selector #"^/+" "")))]
    (when (or (= real root) (str/starts-with? real (str root "/")))
      real)))

(defn- listing
  "Menu lines for every visible entry in dir."
  [root dir {:keys [host port]}]
  (str/join
   (for [name  (impl/list-dir dir)
         :when (not (or (str/starts-with? name ".") (= "gophermap" name)))
         :let  [path (str dir "/" name)]]
     (gopher/menu-line {:type     (item-type path)
                        :display  name
                        :selector (subs path (count root))
                        :host     host
                        :port     port}))))

(defn- gophermap-line
  "One gophermap line as a menu line. A line with a tab is an item,
  `Tdisplay<TAB>selector<TAB>host<TAB>port`, where missing fields default to
  this server and a relative selector is relative to `here`. Any other line
  is info text."
  [here {:keys [host port]} line]
  (if-not (str/includes? line "\t")
    (gopher/menu-line {:type \i :display line :selector "" :host "error.host" :port 1})
    (let [[display selector h p] (str/split (subs line 1) #"\t")
          selector               (or selector display)
          local?                 (str/blank? h)]
      (gopher/menu-line
       {:type     (first line)
        :display  display
        :selector (if (and local?
                           (not (str/blank? selector))
                           (not (str/starts-with? selector "/"))
                           (not (str/starts-with? selector "URL:")))
                    (str here "/" selector)
                    selector)
        :host     (if local? host h)
        :port     (cond (not (str/blank? p)) p
                        local?               port
                        :else                gopher/default-port)}))))

(defn- menu
  "A directory's menu: its gophermap if it has one, else a listing. In a
  gophermap, a \".\" line ends the menu and a \"*\" line inserts the listing."
  [root dir opts]
  (str (if-let [gophermap (impl/real-path (str dir "/gophermap"))]
         (str/join
          (for [line  (str/split-lines (impl/read-text gophermap))
                :while (not= "." line)]
            (if (= "*" line)
              (listing root dir opts)
              (gophermap-line (subs dir (count root)) opts line))))
         (listing root dir opts))
       ".\r\n"))

(defn- error [msg]
  (str (gopher/menu-line {:type \3 :display msg :selector "" :host "error.host" :port 1})
       ".\r\n"))

(defn- respond
  "What to send for a request line: a string, or {:file path}."
  [root request opts]
  ;; Anything after a tab is a search query; a directory has nothing to search.
  (let [path (resolve-selector root (first (str/split request #"\t")))]
    (cond (nil? path)       (error "Not found")
          (impl/dir? path)  (menu root path opts)
          :else             {:file path})))

(defn start
  "Serve directory `root` over Gopher. `host` and `port` are what menus
  advertise; port 0 picks a free port. Returns the server: .close it to stop.
  On the JVM it is a ServerSocket, already listening. On Node it is a
  net.Server: wait for its \"listening\" event before reading its port."
  [root {:keys [host port] :or {host "localhost" port gopher/default-port}}]
  (let [root (or (impl/real-path (str root))
                 (throw (ex-info "No such directory" {:root root})))]
    (impl/listen port (fn [request bound-port]
                        (respond root request {:host host :port bound-port})))))
