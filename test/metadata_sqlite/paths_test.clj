(ns metadata-sqlite.paths-test
  (:require [clojure.test :refer [deftest is testing]]
            [metadata-sqlite.paths :as sut])
  (:import [java.io File]
           [java.nio.file Files]
           [java.nio.file.attribute FileAttribute]))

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

(defn- write-file
  [^File root path]
  (let [file (File. root path)]
    (.mkdirs (.getParentFile file))
    (.createNewFile file)
    file))

(deftest extension-and-basename-test
  (testing "extensions are lower-cased and omit the dot"
    (is (= "jpg" (sut/extension "photo.jpg")))
    (is (= "jpg" (sut/extension "photo.JPG")))
    (is (= "jpeg" (sut/extension "photo.jpeg")))
    (is (= "png" (sut/extension "photo.png")))
    (is (nil? (sut/extension "photo")))
    (is (nil? (sut/extension ".jpg"))))
  (testing "basename removes only the final extension"
    (is (= "file" (sut/basename "file.jpg")))
    (is (= "file.name" (sut/basename "file.name.jpg")))
    (is (= "file" (sut/basename "file")))
    (is (= ".hidden" (sut/basename ".hidden")))))

(deftest image-file?-test
  (is (sut/image-file? "photo.jpg"))
  (is (sut/image-file? "photo.JPG"))
  (is (sut/image-file? "photo.jpeg"))
  (is (sut/image-file? "photo.JPEG"))
  (is (not (sut/image-file? "photo.png")))
  (is (not (sut/image-file? "photo.txt")))
  (is (not (sut/image-file? "xjpg")))
  (is (not (sut/image-file? "photo.jpg.txt"))))

(deftest image-identity-test
  (testing "year, month, project and version come from the path"
    (is (= {:path "/photos/2024/09/Project/photo.jpg"
            :year "2024"
            :month "09"
            :project "Project"
            :version "photo"
            :id "202409Projectphoto"}
           (sut/image-identity "/photos/2024/09/Project/photo.jpg"))))
  (testing "the extension may be any supported case"
    (is (= "202409Projectphoto"
           (:id (sut/image-identity "/photos/2024/09/Project/photo.JPEG")))))
  (testing "malformed paths are rejected"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"four digit year"
                          (sut/image-identity "/photos/24/09/Project/photo.jpg")))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"two digit month"
                          (sut/image-identity "/photos/2024/9/Project/photo.jpg")))
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"four digit year"
                          (sut/image-identity "/photos/photo.jpg")))))

(deftest discover-test
  (let [root (temp-dir)]
    (try
      (write-file root "2024/01/Project/a.jpg")
      (write-file root "2024/01/Project/b.JPG")
      (write-file root "2024/01/Project/c.jpeg")
      (write-file root "2024/01/Project/d.png")
      (write-file root "2024/01/Project/.hidden.jpg")
      (write-file root "2024/02/Other/e.jpg")
      (testing "a directory is read non-recursively by default"
        (is (= #{"a.jpg" "b.JPG" "c.jpeg"}
               (set (map #(.getName ^File %)
                         (:files (sut/discover
                                   [(File. root "2024/01/Project")]
                                   {})))))))
      (testing "recursive discovery descends into subdirectories"
        (is (= #{"a.jpg" "b.JPG" "c.jpeg" "e.jpg"}
               (set (map #(.getName ^File %)
                         (:files (sut/discover [root] {:recursive? true})))))))
      (testing "a file can be given directly"
        (is (= ["a.jpg"]
               (map #(.getName ^File %)
                    (:files (sut/discover [(File. root "2024/01/Project/a.jpg")] {}))))))
      (testing "missing paths and non-images are reported"
        (let [{:keys [files errors]} (sut/discover [(File. root "missing.jpg")
                                                    (File. root "2024/01/Project/d.png")]
                                                   {})]
          (is (empty? files))
          (is (= 2 (count errors)))))
      (testing "duplicate arguments are deduplicated"
        (is (= 3 (count (:files (sut/discover
                                  [(File. root "2024/01/Project")
                                   (File. root "2024/01/Project")]
                                  {}))))))
      (finally
        (delete-tree root)))))
