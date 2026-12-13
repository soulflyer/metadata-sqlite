(defproject metadata-sqlite "0.1.0"
  :description "Import image metadata into the SQLite photos database"
  :url "https://github.com/soulflyer/metadata-sqlite"
  :license {:name "Eclipse Public License"
            :url "http://www.eclipse.org/legal/epl-v10.html"}
  :dependencies [[org.clojure/clojure "1.12.5"]
                 [org.clojure/tools.cli "1.4.256"]
                 [com.drewnoakes/metadata-extractor "2.22.0"]
                 [com.github.seancorfield/next.jdbc "1.4.72"]
                 [org.xerial/sqlite-jdbc "3.49.1.0"]
                 [image-lib "0.4.0"]]
  :main metadata-sqlite.core
  :uberjar-name "save-meta.jar"
  :profiles {:uberjar {:aot :all}})
