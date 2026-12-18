# Change Log
All notable changes to this project will be documented in this file. This change log follows the conventions of [keepachangelog.com](http://keepachangelog.com/).

## [Unreleased]
### Added
- Server: a `gophermap` file in a directory serves as its menu.
- Interactive menu browsing: `gophure browse <url>`.
- Node.js support: the client, server and CLI now run on ClojureScript.
- Gopher server that serves a directory tree.
- Gopher client and `get` command line.
- Menu and gopher:// URL parsing.

### Changed
- Build with deps.edn instead of Leiningen.
- Use plain Java sockets instead of aleph, gloss and manifold.
