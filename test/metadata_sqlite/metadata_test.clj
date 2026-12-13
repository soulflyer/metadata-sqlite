(ns metadata-sqlite.metadata-test
  (:require [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]]
            [metadata-sqlite.fields :as fields]
            [metadata-sqlite.metadata :as sut]))

(def fixture
  (io/file "test/fixtures/photos/2024/01/Test-Project/fixture.jpg"))

(deftest selected-metadata-test
  (let [{:keys [fields collisions]} (sut/selected-metadata fixture)]
    (testing "known EXIF and IPTC fields are extracted and normalised"
      (is (= "TestMake" (get fields "Make")))
      (is (= "TestModel" (get fields "Model")))
      (is (= "Test Artist" (get fields "Artist")))
      (is (= "Test Object" (get fields "Object-Name")))
      (is (= "Test caption" (get fields "Caption-Abstract")))
      (is (= "400" (get fields "ISO-Speed-Ratings")))
      (is (= "f/4.5" (get fields "F-Number")))
      (is (= "2024:01:15 10:30:00" (get fields "Date-Time-Original"))))
    (testing "XMP rating is imported"
      (is (= "4" (get fields "Rating"))))
    (testing "keywords are deliberately ignored"
      (is (not (contains? fields "Keywords"))))
    (testing "there are no field-name collisions"
      (is (empty? collisions)))))

(deftest normalise-test
  (testing "only curated fields are kept, spaces and slashes become hyphens"
    (is (= {:fields {"Caption-Abstract" "c"
                     "Focal-Length-35" "50 mm"}
            :collisions []}
           (sut/normalise {"Caption/Abstract" "c"
                           "Keywords" "a;b"
                           "Focal Length 35" "50 mm"
                           "Not Curated" "x"}))))
  (testing "a normalisation collision keeps the first field and reports the other"
    (with-redefs [fields/field-list ["Caption/Abstract" "Caption Abstract"]]
      (is (= {:fields {"Caption-Abstract" "first"}
              :collisions [{:field "Caption-Abstract"
                            :kept "first"
                            :dropped "second"}]}
             (sut/normalise {"Caption/Abstract" "first"
                             "Caption Abstract" "second"}))))))
