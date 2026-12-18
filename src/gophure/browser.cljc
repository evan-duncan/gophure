(ns gophure.browser
  "Interactive Gopher menu browsing. The state is {:history [menu ...]},
  where each menu is a seq of parsed items and the last one is on screen."
  (:require [clojure.string :as str]
            [gophure.client :as client]
            [gophure.gopher :as gopher]
            [gophure.impl.io :as io]))

(def help
  "Commands:
  <n>            open item n
  <n> <words>    search with item n
  b              go back
  <gopher-url>   open a URL
  (empty)        show the menu again
  ?              this help
  q              quit
Text prints to the screen. Other files are saved to the current directory.")

(defn- link? [{:keys [type]}]
  (not (#{\i \3} type)))

(defn render
  "Render a menu with its links numbered from 1."
  [items]
  (let [n (volatile! 0)]
    (str/join "\n"
              (for [{:keys [type display] :as item} items]
                (if (link? item)
                  (let [s (str (vswap! n inc))]
                    (str (subs "   " (min 3 (count s))) s " [" type "] " display))
                  (str "        " display))))))

(defn- file-name [selector]
  (let [name (last (str/split selector #"/"))]
    (if (or (str/blank? name) (#{"." ".."} name)) "download" name)))

(defn- open
  "Open an item. Menus are shown and pushed onto the history; text is shown;
  other files are saved."
  [state {:keys [type host port selector]} query]
  (let [fetch #(client/fetch host port (cond-> selector query (str \tab query)))]
    (cond
      (and (= type \7) (nil? query))
      (do (println "Searching needs words: <n> <words>") state)

      (#{\1 \7} type)
      (io/then (fetch)
               (fn [body]
                 (let [items (gopher/parse-menu (io/utf8 body))]
                   (println (render items))
                   (update state :history conj items))))

      (and (= type \h) (str/starts-with? selector "URL:"))
      (do (println (subs selector 4)) state)

      (#{\0 \h} type)
      (io/then (fetch) (fn [body] (print (gopher/text (io/utf8 body))) (flush) state))

      (#{\4 \5 \6 \9 \g \I \d \s \;} type)
      (io/then (fetch)
               (fn [body]
                 (let [name (file-name selector)]
                   (io/save! name body)
                   (println "Saved" name)
                   state)))

      :else
      (do (println "Unsupported item type:" type) state))))

(defn step
  "Act on one line of input. Returns the next state, or nil to quit. On Node
  the state may come in a Promise."
  [state line]
  (let [line        (str/trim line)
        menu        (peek (:history state))
        [_ n query] (re-matches #"(\d+)(?:\s+(.+))?" line)]
    (cond
      (= "q" line)  nil
      (= "" line)   (do (some-> menu render println) state)
      (= "?" line)  (do (println help) state)
      (= "b" line)  (if (next (:history state))
                      (let [state (update state :history pop)]
                        (println (render (peek (:history state))))
                        state)
                      (do (println "Nothing to go back to.") state))
      (str/starts-with? line "gopher://")
      (open state (gopher/parse-url line) nil)
      n             (if-let [item (get (filterv link? menu) (dec (parse-long n)))]
                      (open state item query)
                      (do (println "No item" n) state))
      :else         (do (println "Unknown command. Type ? for help.") state))))

(defn browse
  "Browse interactively, starting at url."
  [url]
  (println "Type ? for help.")
  (io/prompt-loop "gophure> " step {:history []} url))
