# Change Log
All notable changes to this project will be documented in this file. This change log follows the conventions of [keepachangelog.com](http://keepachangelog.com/).

## [Unreleased]
### Added
- Client: `gophers://` URLs over TLS with certificate and host name checks; IPv6 hosts in brackets.
- Browser: `$PAGER` for text, bookmarks (`a`, `m`), reload (`r`), the current URL (`u`), and `s`/`s!` to save any item under a chosen name.
- Browser: telnet, tn3270 and CSO items say which command to run; `+` mirror items open as the item before them.
- Server: generated listings end with a search item for the directory.
- Server: a `URL:` selector gets an HTML page redirecting to the URL, for clients that cannot follow it themselves.
- Server: `--max-typos n` sets how fuzzy searches are.
- Server: logs each request to stderr.
- Server: listings type html, sound, video, documents, BinHex and uuencoded files by extension; html is searched by its text.
- Server: serves a generated `caps.txt` unless the hole has one.
- Server: `--bind addr`, `--user name` (drop privileges after binding) and `--max-connections n`.
- Server: stops gracefully on SIGINT and SIGTERM; `gophure.server/stop` does the same for library use.
- Server: a `gophermap` file in a directory serves as its menu, with Bucktooth globs, the `?` type and `gophertag` names.
- Server: type 7 searches over a directory's file names and text, fuzzy and ranked.
- Server: `--hide-unlisted` refuses dotfiles, gophermaps and gophertags even by selector.
- An Allium spec (`spec/gophure.allium`) and tests generated from it.
- Interactive menu browsing: `gophure browse <url>`.
- Node.js support: the client, server and CLI now run on ClojureScript.
- Gopher server that serves a directory tree.
- Gopher client and `get` command line.
- Menu and gopher:// URL parsing.

### Changed
- Build with deps.edn instead of Leiningen.
- Use plain Java sockets instead of aleph, gloss and manifold.
- Server: a request line over 1 KiB is refused instead of cut short.

### Fixed
- Client: a menu line without a tab reads as info text instead of a link that crashed the browser.
- Server: a Gopher+ request (`\t+`, `\t!`, `\t$`) to a directory gets its menu instead of a search matching every file.
- Server: a file whose name holds a tab or line break no longer breaks its directory's menu.
- Client: text ending in a `.` line has `..`-escaped lines restored.
- Server: a request line must arrive within 10 seconds in all, not just 10 seconds between bytes.
- Server: an error while answering, such as an unreadable file, gets an error reply instead of crashing the Node server.
- Server: a link leading outside the served directory is no longer listed.
- Browser: `GOPHER://` URLs in upper case open.
