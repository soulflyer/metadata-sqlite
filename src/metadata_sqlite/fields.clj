(ns metadata-sqlite.fields
  "Metadata fields imported from an image.

  The names are the tag names reported by metadata-extractor. Before being
  written to the database they are normalised: spaces and slashes become
  hyphens, so `Caption/Abstract` becomes `Caption-Abstract`."
  (:require [clojure.string :as str]))

(def field-list
  ["Aperture Value"
   "Artist"
   "By-Line"
   "Camera Owner Name"
   "Caption/Abstract"
   "Color Space"
   "Copyright"
   "Copyright Notice"
   "Data Precision"
   "Date/Time Digitized"
   "Date/Time Original"
   "Exposure Bias Value"
   "Exposure Mode"
   "Exposure Program"
   "Exposure Time"
   "F-Number"
   "File Modified Date"
   "Flash"
   "Focal Length"
   "Focal Length 35"
   "ISO Speed Ratings"
   "Image Height"
   "Image Width"
   "Keywords"
   "Lens"
   "Make"
   "Metering Mode"
   "Model"
   "Object Name"
   "Rating"
   "Reference Date"
   "Software"
   "Special Instructions"
   "User Comment"
   "White Balance"
   "White Balance Mode"])

(def core-fields
  "Fields stored in columns of the images table."
  #{"Rating" "Object-Name" "Caption-Abstract"})

(def ignored-fields
  "Fields that are extracted but deliberately not imported.

  Keywords are curated in hinh-anh after import, so importing them from the
  file would be misleading."
  #{"Keywords"})

(defn normalise-field-name
  "Convert a metadata-extractor tag name to the field name stored in
  image_metadata."
  [field]
  (str/replace field #"[ /]" "-"))
