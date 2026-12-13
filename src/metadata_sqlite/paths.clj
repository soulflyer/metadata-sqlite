(ns metadata-sqlite.paths
  "Image discovery and path-derived image identity.

  Images are expected to live at `.../yyyy/mm/project/filename.ext`. The
  directory names provide the year, month and project; the filename without
  its extension provides the version."
  (:require [clojure.string :as str])
  (:import [java.io File]
           [java.nio.file Files Path]))

(def image-extensions #{"jpg" "jpeg"})

(defn extension
  "The lower-case extension of filename, without the dot, or nil."
  [filename]
  (let [i (.lastIndexOf ^String filename ".")]
    (when (pos? i)
      (str/lower-case (subs filename (inc i))))))

(defn image-file?
  [filename]
  (contains? image-extensions (extension filename)))

(defn basename
  "Filename without its final extension.

  (basename \"file.jpg\")      => \"file\"
  (basename \"file.name.jpg\") => \"file.name\"
  (basename \"file\")          => \"file\""
  [filename]
  (let [i (.lastIndexOf ^String filename ".")]
    (if (pos? i)
      (subs filename 0 i)
      filename)))

(defn- ->path
  ^Path [path]
  (cond
    (instance? Path path) path
    (instance? File path) (.toPath ^File path)
    :else (.toPath (File. (str path)))))

(defn- directory-name
  [^Path path]
  (some-> path .getFileName str))

(defn image-identity
  "Derive `{:path :year :month :project :version :id}` from an image path.

  Throws ExceptionInfo when the path is not under a `yyyy/mm/project`
  directory tree or when the year and month are malformed."
  [path]
  (let [^Path absolute (-> (->path path) .toAbsolutePath .normalize)
        path-string (str absolute)
        filename (str (.getFileName absolute))
        project-path (.getParent absolute)
        month-path (some-> project-path .getParent)
        year-path (some-> month-path .getParent)
        project (directory-name project-path)
        month (directory-name month-path)
        year (directory-name year-path)
        version (basename filename)]
    (when-not (and year (re-matches #"\d{4}" year))
      (throw (ex-info (str "Invalid image path " path-string
                           ": expected a four digit year directory")
                      {:type ::invalid-path :path path-string :reason :year})))
    (when-not (and month (re-matches #"\d{2}" month))
      (throw (ex-info (str "Invalid image path " path-string
                           ": expected a two digit month directory")
                      {:type ::invalid-path :path path-string :reason :month})))
    (when (str/blank? project)
      (throw (ex-info (str "Invalid image path " path-string
                           ": expected a project directory")
                      {:type ::invalid-path :path path-string :reason :project})))
    (when (str/blank? version)
      (throw (ex-info (str "Invalid image path " path-string
                           ": expected a filename")
                      {:type ::invalid-path :path path-string :reason :version})))
    {:path path-string
     :year year
     :month month
     :project project
     :version version
     :id (str year month project version)}))

(defn- hidden?
  [^File file]
  (str/starts-with? (.getName file) "."))

(defn- absolute-path
  [^File file]
  (-> file .toPath .toAbsolutePath .normalize str))

(defn- image-files-under
  "Images directly under dir, or below it when recursive?."
  [^File dir recursive? errors]
  (let [children (.listFiles dir)]
    (if (nil? children)
      (do
        (vswap! errors conj {:path (str dir) :message "Could not read directory"})
        [])
      (mapcat
        (fn [^File child]
          (cond
            (Files/isSymbolicLink (.toPath child))
            []

            (and (.isDirectory child) recursive? (not (hidden? child)))
            (image-files-under child true errors)

            (and (.isFile child)
                 (not (hidden? child))
                 (image-file? (.getName child)))
            [child]

            :else
            []))
        children))))

(defn discover
  "Expand paths into a sorted, deduplicated sequence of image files.

  Returns `{:files [...] :errors [...]}`. A path may be an image file or a
  directory. Directories are read non-recursively unless `:recursive?` is true.
  Hidden entries, unsupported extensions and symbolic links encountered while
  walking a directory are skipped."
  [paths {:keys [recursive?]}]
  (let [errors (volatile! [])
        files
        (reduce
          (fn [acc path]
            (let [^File file (File. (str path))]
              (cond
                (not (.exists file))
                (do
                  (vswap! errors conj
                          {:path (str path) :message "No such file or directory"})
                  acc)

                (and (Files/isSymbolicLink (.toPath file))
                     (not (.isFile file)))
                (do
                  (vswap! errors conj
                          {:path (str path) :message "Symbolic links are not followed"})
                  acc)

                (.isDirectory file)
                (into acc (image-files-under file recursive? errors))

                (and (.isFile file) (image-file? (.getName file)))
                (conj acc file)

                (.isFile file)
                (do
                  (vswap! errors conj
                          {:path (str path) :message "Not a JPEG image"})
                  acc)

                :else
                (do
                  (vswap! errors conj
                          {:path (str path) :message "Not a regular file or directory"})
                  acc))))
          []
          paths)]
    {:files (->> files
                 (reduce (fn [m file]
                           (assoc m (absolute-path file) file))
                         {})
                 vals
                 (sort-by absolute-path)
                 vec)
     :errors @errors}))
