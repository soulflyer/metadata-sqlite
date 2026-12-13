(ns metadata-sqlite.core-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [image-lib.db :as idb]
            [metadata-sqlite.core :as sut]
            [metadata-sqlite.sqlite :as sqlite])
  (:import [java.io File]
           [java.nio.file CopyOption Files StandardCopyOption]
           [java.nio.file.attribute FileAttribute]))

(def ^:private fixture
  "test/fixtures/photos/2024/01/Test-Project/fixture.jpg")

(def ^:private other-fixture
  "test/fixtures/photos/2024/02/Other-Project/other.jpg")

(defn- temp-dir
  ^File []
  (.toFile (Files/createTempDirectory "metadata-sqlite-test"
                                      (make-array FileAttribute 0))))

(defn- delete-tree
  [^File file]
  (when (.isDirectory file)
    (doseq [child (or (.listFiles file) [])]
      (delete-tree child)))
  (.delete file))

(defn- copy-fixture
  [source ^File target]
  (.mkdirs (.getParentFile target))
  (Files/copy (.toPath (io/file source))
              (.toPath target)
              (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING]))
  target)

(defn- run-cli
  [& args]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        code (binding [*out* out *err* err]
               (sut/run (vec args)))]
    {:code code :out (str out) :err (str err)}))

(defn- db-path
  [^File dir]
  (str (File. dir "photos.db")))

(deftest usage-test
  (testing "help"
    (let [{:keys [code out]} (run-cli "--help")]
      (is (= 0 code))
      (is (re-find #"Usage: save-meta" out))))
  (testing "version"
    (let [{:keys [code out]} (run-cli "--version")]
      (is (= 0 code))
      (is (= "0.1.0\n" out))))
  (testing "no paths"
    (let [{:keys [code err]} (run-cli)]
      (is (= 2 code))
      (is (re-find #"No paths given" err))))
  (testing "unknown option"
    (let [{:keys [code err]} (run-cli "--nonsense")]
      (is (= 2 code))
      (is (re-find #"Unknown option" err))))
  (testing "invalid mode"
    (let [{:keys [code err]} (run-cli "--mode" "nonsense" fixture)]
      (is (= 2 code))
      (is (re-find #"must be one of" err)))))

(deftest import-fixture-test
  (let [dir (temp-dir)
        database (db-path dir)]
    (try
      (let [{:keys [code out]} (run-cli "-d" database fixture)]
        (is (= 0 code) out)
        (is (re-find #"Inserted:\s+1" out))
        (is (re-find #"Metadata rows: 14" out)))
      (let [db (sqlite/datasource database)]
        (is (= {:id "202401Test-Projectfixture"
                :year "2024"
                :month "01"
                :project "Test-Project"
                :version "fixture"
                :rating 4.0
                :object-name "Test Object"
                :caption "Test caption"}
               (idb/query-one db "select * from images where id = ?"
                              ["202401Test-Projectfixture"])))
        (is (= "TestMake"
               (:value (idb/query-one db
                                      "select value from image_metadata where image_id = ? and field = ?"
                                      ["202401Test-Projectfixture" "Make"]))))
        (is (empty? (idb/query db "select * from image_keywords" []))))
      (finally
        (delete-tree dir)))))

(deftest insert-skips-existing-test
  (let [dir (temp-dir)
        database (db-path dir)]
    (try
      (is (= 0 (:code (run-cli "-d" database fixture))))
      (let [{:keys [code out]} (run-cli "-d" database fixture)]
        (is (= 0 code))
        (is (re-find #"Skipped:\s+1" out)))
      (let [db (sqlite/datasource database)]
        (is (= 1 (:count (idb/query-one db "select count(*) as count from images" [])))))
      (finally
        (delete-tree dir)))))

(deftest dry-run-does-not-create-the-database-test
  (let [dir (temp-dir)
        database (db-path dir)]
    (try
      (is (not (.exists (File. database))))
      (let [{:keys [code out]} (run-cli "-d" database "--dry-run" fixture)]
        (is (= 0 code))
        (is (re-find #"Would insert:\s+1" out))
        (is (not (.exists (File. database)))))
      (finally
        (delete-tree dir)))))

(deftest dry-run-reports-existing-images-test
  (let [dir (temp-dir)
        database (db-path dir)]
    (try
      (is (= 0 (:code (run-cli "-d" database fixture))))
      (let [{:keys [code out]} (run-cli "-d" database "--dry-run" fixture)]
        (is (= 0 code))
        (is (re-find #"Skipped:\s+1" out)))
      (let [db (sqlite/datasource database)]
        (is (= 1 (:count (idb/query-one db "select count(*) as count from images" [])))))
      (finally
        (delete-tree dir)))))

(deftest recursive-import-test
  (let [dir (temp-dir)
        database (db-path dir)
        photos (File. dir "photos")]
    (try
      (copy-fixture fixture (File. photos "2024/01/Project/a.jpg"))
      (copy-fixture other-fixture (File. photos "2024/02/Other/b.jpg"))
      (let [{:keys [code out]} (run-cli "-r" "-d" database (str photos))]
        (is (= 0 code) out))
      (let [db (sqlite/datasource database)]
        (is (= 2 (:count (idb/query-one db "select count(*) as count from images" []))))
        (is (= 2 (:count (idb/query-one db "select count(*) as count from images where rating is not null" [])))))
      (finally
        (delete-tree dir)))))

(deftest invalid-path-test
  (let [dir (temp-dir)
        database (db-path dir)]
    (try
      (copy-fixture fixture (File. dir "photo.jpg"))
      (let [{:keys [code err]} (run-cli "-d" database (str (File. dir "photo.jpg")))]
        (is (= 1 code))
        (is (re-find #"Invalid image path" err)))
      (finally
        (delete-tree dir)))))

(deftest corrupt-file-does-not-stop-the-import-test
  (let [dir (temp-dir)
        database (db-path dir)
        project (File. dir "photos/2024/01/Project")]
    (try
      (.mkdirs project)
      (spit (File. project "bad.jpg") "not a jpeg")
      (copy-fixture fixture (File. project "good.jpg"))
      (let [{:keys [code err]} (run-cli "-d" database (str project))]
        (is (= 1 code))
        (is (re-find #"Failed:" err)))
      (let [db (sqlite/datasource database)]
        (is (= 1 (:count (idb/query-one db "select count(*) as count from images" [])))))
      (finally
        (delete-tree dir)))))

(deftest duplicate-id-test
  (let [dir (temp-dir)
        database (db-path dir)
        project (File. dir "photos/2024/01/Project")]
    (try
      (copy-fixture fixture (File. project "photo.jpg"))
      (copy-fixture fixture (File. project "photo.jpeg"))
      (let [{:keys [code err]} (run-cli "-d" database (str project))]
        (is (= 1 code))
        (is (re-find #"Duplicate image id" err)))
      (let [db (sqlite/datasource database)]
        (is (= 1 (:count (idb/query-one db "select count(*) as count from images" [])))))
      (finally
        (delete-tree dir)))))

(deftest no-migrate-requires-a-schema-test
  (let [dir (temp-dir)
        database (db-path dir)]
    (try
      (let [{:keys [code err]} (run-cli "-d" database "--no-migrate" fixture)]
        (is (= 1 code))
        (is (re-find #"no images table" err)))
      (finally
        (delete-tree dir)))))
