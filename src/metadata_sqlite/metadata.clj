(ns metadata-sqlite.metadata
  "Extract and normalise image metadata with metadata-extractor."
  (:require [metadata-sqlite.fields :as fields])
  (:import [com.drew.imaging ImageMetadataReader]
           [com.drew.metadata Directory Metadata Tag]
           [com.drew.metadata.xmp XmpDirectory]
           [java.io File]))

(defn- tag-map
  [^Directory directory]
  (reduce (fn [m ^Tag tag]
            (assoc m (.getTagName tag) (.getDescription tag)))
          {}
          (.getTags directory)))

(defn- xmp-properties
  "XMP properties keyed by their local name, e.g. `xmp:Rating` -> `Rating`."
  [^XmpDirectory directory]
  (reduce-kv (fn [m path value]
               (if-let [[_ local-name] (re-matches #"[^:]+:(.+)" path)]
                 (assoc m local-name value)
                 m))
             {}
             (.getXmpProperties directory)))

(defn raw-metadata
  "Return every tag description in file keyed by tag name.

  Directories are read in the order metadata-extractor returns them. If the
  same tag name appears in more than one directory the later description wins.
  XMP properties are added last, so `xmp:Rating` becomes `Rating` and takes
  precedence over an EXIF or IPTC value."
  [^File file]
  (let [metadata (ImageMetadataReader/readMetadata file)
        raw (reduce (fn [m ^Directory directory]
                      (merge m (tag-map directory)))
                    {}
                    (.getDirectories ^Metadata metadata))
        xmp (first (.getDirectoriesOfType ^Metadata metadata XmpDirectory))]
    (merge raw (when xmp (xmp-properties xmp)))))

(defn normalise
  "Normalise raw metadata for storage.

  Returns `{:fields {...} :collisions [...]}`.

  `:fields` is keyed by the database field name, in `field-list` order, and
  excludes ignored fields such as `Keywords`. A collision is recorded when two
  selected fields normalise to the same name with different values; the first
  field in `field-list` is kept."
  [raw]
  (let [collisions (volatile! [])]
    {:fields
     (reduce
       (fn [m field]
         (if (or (not (contains? raw field))
                 (contains? fields/ignored-fields field))
           m
           (let [value (get raw field)
                 field-name (fields/normalise-field-name field)]
             (if (and (contains? m field-name)
                      (not= (get m field-name) value))
               (do
                 (vswap! collisions conj
                         {:field field-name
                          :kept (get m field-name)
                          :dropped value})
                 m)
               (assoc m field-name value)))))
       {}
       fields/field-list)
     :collisions @collisions}))

(defn selected-metadata
  "Extract the curated metadata fields from file.

  Returns the same shape as `normalise`."
  [^File file]
  (normalise (raw-metadata file)))
