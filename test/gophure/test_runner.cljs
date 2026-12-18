(ns gophure.test-runner
  "Runs the tests on Node and sets the exit code."
  (:require [cljs.test :as t]
            [gophure.client-test]
            [gophure.operations-test]
            [gophure.server-test]
            [gophure.spec-browser-test]
            [gophure.spec-server-test]))

(defmethod t/report [::t/default :end-run-tests] [m]
  (when-not (t/successful? m) (set! (.-exitCode js/process) 1)))

(set! *main-cli-fn* #(t/run-tests 'gophure.client-test 'gophure.operations-test 'gophure.server-test 'gophure.spec-server-test 'gophure.spec-browser-test))
