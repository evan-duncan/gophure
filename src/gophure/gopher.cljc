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
  terminating \".\" line."
  [text]
  (for [line  (str/split-lines text)
        :while (not= "." line)
        :when (seq line)
        :let  [[display selector host port] (str/split (subs line 1) #"\t")]]
    {:type     (first line)
     :display  display
     :selector selector
     :host     host
     :port     (some-> port parse-long)}))

(defn- decode [s]
  #?(:clj  (java.net.URLDecoder/decode (str/replace s "+" "%2B") "UTF-8")
     :cljs (js/decodeURIComponent s)))

(defn- encode [s]
  #?(:clj  (.toASCIIString (java.net.URI. nil nil s nil))
     :cljs (js/encodeURI s)))

(defn parse-url
  "Parse a gopher:// URL (RFC 4266) into {:host :port :type :selector}.
  A missing type means a menu (1); a search query is the selector's %09 part."
  [url]
  (let [[_ host port path] (re-matches #"(?i)gopher://([^/:]+)(?::(\d+))?/?(.*)" url)
        path               (decode path)]
    {:host     host
     :port     (if port (parse-long port) default-port)
     :type     (if (seq path) (first path) \1)
     :selector (if (seq path) (subs path 1) "")}))

(defn url
  "Render a menu item as a gopher:// URL."
  [{:keys [host port type selector]}]
  (str "gopher://" host (when (not= port default-port) (str ":" port))
       (encode (str "/" type selector))))

(defn text
  "A text response as the document it carries. When the server ended it with
  a \".\" line, as RFC 1436 asks, that line goes and the \"..\" a server
  writes for a line starting with \".\" goes back to \".\". A response
  without the \".\" line is sent as-is, so it is left as-is."
  [s]
  (if-let [[_ body] (re-find #"(?s)^(.*\n)?\.\r?\n$" s)]
    (str/replace (str body) #"(?m)^\.\." ".")
    s))
