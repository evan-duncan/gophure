(ns gophure.gopher
  "Gopher protocol (RFC 1436) pieces shared by the client and the server."
  (:require [clojure.string :as str]))

(def default-port 70)

(defn menu-line
  "Render one menu item as a Gopher menu line."
  [{:keys [type display selector host port]}]
  (str type display \tab selector \tab host \tab port "\r\n"))

(defn parse-menu
  "Parse a Gopher menu response into a seq of item maps, stopping at the
  terminating \".\" line. A line without a tab is not an item; it reads as
  info text, so a broken menu cannot offer links that lead nowhere."
  [text]
  (for [line  (str/split-lines text)
        :while (not= "." line)
        :when (seq line)
        :let  [[display selector host port] (str/split (subs line 1) #"\t")]]
    (if (str/includes? line "\t")
      {:type     (first line)
       :display  display
       :selector selector
       :host     host
       :port     (some-> port parse-long)}
      {:type \i :display line :selector "" :host nil :port nil})))

(defn- decode [s]
  #?(:clj  (java.net.URLDecoder/decode (str/replace s "+" "%2B") "UTF-8")
     :cljs (js/decodeURIComponent s)))

(defn- encode [s]
  #?(:clj  (.toASCIIString (java.net.URI. nil nil s nil))
     :cljs (js/encodeURI s)))

(defn parse-url
  "Parse a gopher:// or gophers:// URL (RFC 4266) into
  {:host :port :type :selector}, with :tls true for gophers://. A missing type
  means a menu (1); a search query is the selector's %09 part. An IPv6 host
  is written in brackets, as in gopher://[::1]/."
  [url]
  (let [[_ scheme v6 host port path]
        (or (re-matches #"(?i)(gophers?)://(?:\[([0-9a-fA-F:.]+)\]|([^/:\[\]]+))(?::(\d+))?(?:/(.*))?" url)
            (throw (ex-info (str "Not a gopher URL: " url) {:url url})))
        path (decode (str path))]
    (cond-> {:host     (or v6 host)
             :port     (if port (parse-long port) default-port)
             :type     (if (seq path) (first path) \1)
             :selector (if (seq path) (subs path 1) "")}
      (= "gophers" (str/lower-case scheme)) (assoc :tls true))))

(defn url
  "Render a menu item as a gopher:// URL, or gophers:// when it has :tls."
  [{:keys [host port type selector tls]}]
  (str (if tls "gophers" "gopher") "://"
       (if (str/includes? (str host) ":") (str "[" host "]") host)
       (when (not= port default-port) (str ":" port))
       (encode (str "/" type selector))))

(defn inherit-tls
  "The items of a menu fetched from `from`. A menu line cannot say whether a
  server speaks TLS, so when the menu came over TLS, items on the same host
  and port are marked :tls too; others stay plain."
  [{:keys [host port tls]} items]
  (if tls
    (map #(cond-> %
            (and (= (str/lower-case (str host)) (str/lower-case (str (:host %))))
                 (= port (:port %)))
            (assoc :tls true))
         items)
    items))

(defn text
  "A text response as the document it carries. When the server ended it with
  a \".\" line, as RFC 1436 asks, that line goes and the \"..\" a server
  writes for a line starting with \".\" goes back to \".\". A response
  without the \".\" line is sent as-is, so it is left as-is."
  [s]
  (if-let [[_ body] (re-find #"(?s)^(.*\n)?\.\r?\n$" s)]
    (str/replace (str body) #"(?m)^\.\." ".")
    s))
