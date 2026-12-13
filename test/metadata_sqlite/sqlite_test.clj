(ns metadata-sqlite.sqlite-test
  (:require [clojure.test :refer [deftest is testing]]
            [image-lib.db :as idb]
            [metadata-sqlite.sqlite :as sut])
  (:import [java.io File]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

(def ^:private identity
  {:id "202401Projectphoto"
   :year "2024"
   :month "01"
   :project "Project"
   :version "photo"})

(def ^:private fields
  {"Rating" "4"
   "Object-Name" "Title"
   "Caption-Abstract" "Caption"
   "Keywords" "alpha;beta"
   "Make" "TestMake"
   "Empty" ""})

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

(defn- test-db
  [^File dir]
  (let [path (str (File. dir "photos.db"))]
    (sut/migrate! path)
    [(sut/datasource path) path]))

(defn- rows
  [db sql & params]
  (idb/query db sql (vec params)))

(defn- row
  [db sql & params]
  (idb/query-one db sql (vec params)))

(deftest metadata-rows-test
  (testing "core fields, ignored fields and blanks are omitted"
    (is (= [["Make" "TestMake"]]
           (sut/metadata-rows fields))))
  (testing "rows are sorted by field name"
    (is (= [["Artist" "A"] ["Make" "M"]]
           (sut/metadata-rows {"Make" "M" "Artist" "A"})))))

(deftest image-params-test
  (testing "core fields are mapped to image columns"
    (is (= ["202401Projectphoto" "2024" "01" "Project" "photo"
            4.0 "Title" "Caption"]
           (sut/image-params identity fields))))
  (testing "blank core values become nil"
    (is (= [nil nil]
           (subvec (sut/image-params identity {"Object-Name" ""
                                               "Caption-Abstract" "  "})
                   6)))))

(deftest insert-mode-test
  (let [dir (temp-dir)]
    (try
      (let [[db _] (test-db dir)]
        (testing "a new image is inserted with its metadata"
          (is (= {:status :inserted :metadata-rows 1}
                 (sut/import-image! db :insert identity fields)))
          (is (= {:id "202401Projectphoto"
                  :rating 4.0
                  :object-name "Title"
                  :caption "Caption"}
                 (select-keys
                   (row db "select * from images where id = ?" (:id identity))
                   [:id :rating :object-name :caption])))
          (is (= [{:field "Make" :value "TestMake"}]
                 (rows db "select field, value from image_metadata where image_id = ?"
                       (:id identity))))
          (testing "keyword tables are untouched"
            (is (empty? (rows db "select * from image_keywords")))
            (is (empty? (rows db "select * from keywords")))
            (is (empty? (rows db "select * from keyword_parents")))))
        (testing "running again in insert mode skips the image"
          (is (= {:status :skipped :metadata-rows 0}
                 (sut/import-image! db :insert identity fields)))
          (is (= 1 (:count (row db "select count(*) as count from images"))))))
      (finally
        (delete-tree dir)))))

(deftest update-mode-preserves-edited-fields-test
  (let [dir (temp-dir)]
    (try
      (let [[db _] (test-db dir)
            image-id (:id identity)]
        (sut/import-image! db :insert identity fields)
        (idb/execute! db "update images set rating = ?, object_name = ?, caption = ? where id = ?"
                      [3.0 "Edited" "Edited caption" image-id])
        (is (= {:status :updated :metadata-rows 1}
               (sut/import-image! db :update identity
                                  {"Rating" "5"
                                   "Object-Name" "New"
                                   "Caption-Abstract" "New caption"
                                   "Make" "NewMake"})))
        (is (= {:rating 3.0 :object-name "Edited" :caption "Edited caption"}
               (select-keys
                 (row db "select * from images where id = ?" image-id)
                 [:rating :object-name :caption])))
        (testing "imported metadata is refreshed"
          (is (= [{:field "Make" :value "NewMake"}]
                 (rows db "select field, value from image_metadata where image_id = ?"
                       image-id)))))
      (finally
        (delete-tree dir)))))

(deftest replace-mode-overwrites-edited-fields-test
  (let [dir (temp-dir)]
    (try
      (let [[db _] (test-db dir)
            image-id (:id identity)]
        (sut/import-image! db :insert identity fields)
        (idb/execute! db "update images set rating = ?, object_name = ?, caption = ? where id = ?"
                      [3.0 "Edited" "Edited caption" image-id])
        (is (= {:status :updated :metadata-rows 1}
               (sut/import-image! db :replace identity
                                  {"Rating" "5"
                                   "Object-Name" "New"
                                   "Caption-Abstract" "New caption"
                                   "Make" "NewMake"})))
        (is (= {:rating 5.0 :object-name "New" :caption "New caption"}
               (select-keys
                 (row db "select * from images where id = ?" image-id)
                 [:rating :object-name :caption]))))
      (finally
        (delete-tree dir)))))

(deftest planned-status-test
  (let [dir (temp-dir)]
    (try
      (let [[db _] (test-db dir)]
        (is (= :would-insert (sut/planned-status db :insert (:id identity))))
        (sut/import-image! db :insert identity fields)
        (is (= :skipped (sut/planned-status db :insert (:id identity))))
        (is (= :would-update (sut/planned-status db :update (:id identity))))
        (is (= :would-update (sut/planned-status db :replace (:id identity)))))
      (finally
        (delete-tree dir)))))
