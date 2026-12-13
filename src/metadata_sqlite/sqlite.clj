(ns metadata-sqlite.sqlite
  "Reading and writing the SQLite photos database.

  Only the `images` and `image_metadata` tables are touched. Keywords are
  curated elsewhere and are not imported."
  (:require [clojure.string :as str]
            [image-lib.db :as idb]
            [image-lib.migrate :as migrate]
            [metadata-sqlite.fields :as fields]
            [next.jdbc :as jdbc]))

(def default-database-path
  (str (System/getProperty "user.home") "/Pictures/photos.db"))

(defn expand-home
  "Expand a leading ~/ to the current user's home directory."
  [path]
  (if (and (string? path) (str/starts-with? path "~/"))
    (str (System/getProperty "user.home") (subs path 1))
    path))

(defn database-path
  "Resolve the database path from a CLI option, DATABASE_PATH, or the default."
  [cli-path]
  (expand-home (or cli-path (System/getenv "DATABASE_PATH") default-database-path)))

(defn datasource
  [path]
  (jdbc/get-datasource
    {:jdbcUrl (str "jdbc:sqlite:" path
                   "?journal_mode=WAL"
                   "&busy_timeout=5000"
                   "&foreign_keys=on")}))

(defn readonly-datasource
  "A read-only datasource, used by --dry-run so it cannot modify the file."
  [path]
  (jdbc/get-datasource
    {:jdbcUrl (str "jdbc:sqlite:file:" path
                   "?mode=ro"
                   "&busy_timeout=5000")}))

(defn migrate!
  [path]
  (migrate/migrate! {:dbtype "sqlite" :dbname path}))

(defn schema-present?
  [db]
  (boolean
    (jdbc/execute-one! db
                       ["select 1 as present from sqlite_master where type = 'table' and name = 'images'"])))

(defn image-exists?
  [db image-id]
  (boolean
    (jdbc/execute-one! db ["select 1 as present from images where id = ?" image-id])))

(defn- value->string
  [value]
  (cond
    (nil? value) nil
    (string? value) (when-not (str/blank? value) value)
    (coll? value) (let [value (str/join ";" (remove str/blank? (map str value)))]
                    (when-not (str/blank? value) value))
    :else (let [value (str value)]
            (when-not (str/blank? value) value))))

(defn metadata-rows
  "Pairs of `[field value]` to store in image_metadata.

  Core image fields, ignored fields, and blank values are omitted."
  [fields-map]
  (->> fields-map
       (keep (fn [[field value]]
               (when-not (or (contains? fields/core-fields field)
                             (contains? fields/ignored-fields field))
                 (when-let [value (value->string value)]
                   [field value]))))
       (sort-by first)))

(defn image-params
  [{:keys [id year month project version]} fields-map]
  [id year month project version
   (idb/parse-rating (get fields-map "Rating"))
   (value->string (get fields-map "Object-Name"))
   (value->string (get fields-map "Caption-Abstract"))])

(def ^:private image-columns
  "id, year, month, project, version, rating, object_name, caption")

(def ^:private image-placeholders
  "?, ?, ?, ?, ?, ?, ?, ?")

(def ^:private insert-image-sql
  (str "insert into images (" image-columns ") values (" image-placeholders ") "
       "on conflict(id) do nothing"))

(def ^:private update-image-sql
  (str "insert into images (" image-columns ") values (" image-placeholders ") "
       "on conflict(id) do update set "
       "year = excluded.year, "
       "month = excluded.month, "
       "project = excluded.project, "
       "version = excluded.version"))

(def ^:private replace-image-sql
  (str "insert into images (" image-columns ") values (" image-placeholders ") "
       "on conflict(id) do update set "
       "year = excluded.year, "
       "month = excluded.month, "
       "project = excluded.project, "
       "version = excluded.version, "
       "rating = excluded.rating, "
       "object_name = excluded.object_name, "
       "caption = excluded.caption"))

(defn- update-count
  [result]
  (or (:next.jdbc/update-count result) 0))

(defn- write-metadata!
  [tx image-id rows]
  (jdbc/execute-one! tx ["delete from image_metadata where image_id = ?" image-id])
  (doseq [[field value] rows]
    (jdbc/execute-one! tx
                       ["insert into image_metadata (image_id, field, value) values (?, ?, ?)"
                        image-id field value])))

(defn import-image!
  "Write one image and replace its imported metadata.

  `mode` is `:insert`, `:update` or `:replace`. Returns
  `{:status :inserted|:updated|:skipped :metadata-rows n}`."
  [db mode identity fields-map]
  (let [image-id (:id identity)
        rows (metadata-rows fields-map)
        params (image-params identity fields-map)]
    (case mode
      :insert
      (jdbc/with-transaction [tx db]
        (let [result (jdbc/execute-one! tx (into [insert-image-sql] params))
              inserted? (pos? (update-count result))]
          (when inserted?
            (write-metadata! tx image-id rows))
          {:status (if inserted? :inserted :skipped)
           :metadata-rows (if inserted? (count rows) 0)}))

      :update
      (jdbc/with-transaction [tx db]
        (let [exists? (image-exists? tx image-id)]
          (jdbc/execute-one! tx (into [update-image-sql] params))
          (write-metadata! tx image-id rows)
          {:status (if exists? :updated :inserted)
           :metadata-rows (count rows)}))

      :replace
      (jdbc/with-transaction [tx db]
        (let [exists? (image-exists? tx image-id)]
          (jdbc/execute-one! tx (into [replace-image-sql] params))
          (write-metadata! tx image-id rows)
          {:status (if exists? :updated :inserted)
           :metadata-rows (count rows)})))))

(defn planned-status
  "The status a dry run would report for image-id."
  [db mode image-id]
  (if (and db (image-exists? db image-id))
    (case mode
      :insert :skipped
      :update :would-update
      :replace :would-update)
    :would-insert))
