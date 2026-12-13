(ns metadata-sqlite.core
  (:gen-class)
  (:require [clojure.tools.cli :refer [parse-opts]]
            [metadata-sqlite.metadata :as metadata]
            [metadata-sqlite.paths :as paths]
            [metadata-sqlite.sqlite :as sqlite])
  (:import [java.io File]))

(def version "0.1.0")

(def valid-modes #{:insert :update :replace})

(def cli-options
  [["-d" "--database PATH" "SQLite database file (default: ~/Pictures/photos.db)"]
   ["-r" "--recursive" "Recurse into directories"]
   ["-m" "--mode MODE" "How to handle existing images: insert, update or replace"
    :default :insert
    :parse-fn keyword
    :validate [valid-modes "must be one of insert, update, replace"]]
   [nil "--no-migrate" "Do not run migrations; require an existing schema"]
   [nil "--dry-run" "Report what would happen without writing"]
   [nil "--verbose" "Print stack traces for failures"]
   ["-h" "--help"]
   ["-v" "--version"]])

(defn- print-usage
  [summary]
  (println "Usage: save-meta [options] path...")
  (println)
  (println "Import EXIF/IPTC metadata from JPEG files into the SQLite photos database.")
  (println "Keywords are not imported; they are curated after import.")
  (println)
  (println "Options:")
  (println summary))

(defn- print-failure
  [file error verbose?]
  (binding [*out* *err*]
    (println (str "Failed: " file))
    (println (str "  " (or (ex-message error) (str error))))
    (when (and verbose? (instance? Throwable error))
      (.printStackTrace ^Throwable error))))

(defn- discovery-failure
  [{:keys [path message]}]
  {:file path
   :status :failed
   :error (ex-info message {:type ::discovery :path path})})

(defn- collect-identities
  [files]
  (reduce
    (fn [acc file]
      (try
        (let [identity (paths/image-identity file)]
          (update-in acc [:by-id (:id identity)] (fnil conj [])
                     {:file file :identity identity}))
        (catch Exception e
          (update acc :errors conj {:file file :error e}))))
    {:by-id {} :errors []}
    files))

(defn- split-duplicates
  "Keep the first file for each image id and report the rest as failures."
  [{:keys [by-id]}]
  (reduce-kv
    (fn [acc image-id entries]
      (let [[first-entry & duplicates] entries]
        (-> acc
            (update :unique conj first-entry)
            (update :duplicates into
                    (map (fn [entry]
                           (assoc entry :error
                                  (ex-info (str "Duplicate image id " image-id
                                                "; already provided by "
                                                (:file first-entry))
                                           {:type ::duplicate-id
                                            :id image-id
                                            :file (:file entry)})))
                         duplicates)))))
    {:unique [] :duplicates []}
    by-id))

(defn- process-file
  [db mode file dry-run?]
  (let [identity (paths/image-identity file)
        {:keys [fields collisions]} (metadata/selected-metadata file)]
    (doseq [{:keys [field kept dropped]} collisions]
      (println (str "Warning: " (:path identity) ": field " field
                    " has more than one value; kept " (pr-str kept)
                    ", dropped " (pr-str dropped))))
    (if dry-run?
      (let [status (sqlite/planned-status db mode (:id identity))]
        {:status status
         :metadata-rows (if (= :skipped status)
                          0
                          (count (sqlite/metadata-rows fields)))})
      (sqlite/import-image! db mode identity fields))))

(defn- import-file
  [db mode file dry-run?]
  (try
    (assoc (process-file db mode file dry-run?) :file file)
    (catch Exception e
      {:file file :status :failed :error e})))

(defn- tally
  [results]
  (reduce (fn [counts {:keys [status metadata-rows]}]
            (-> counts
                (update status (fnil inc 0))
                (update :metadata-rows (fnil + 0) (or metadata-rows 0))))
          {}
          results))

(defn- print-summary
  [results dry-run?]
  (let [counts (tally results)]
    (if dry-run?
      (do
        (println (format "Would insert:  %d" (get counts :would-insert 0)))
        (println (format "Would update:  %d" (get counts :would-update 0))))
      (do
        (println (format "Inserted:      %d" (get counts :inserted 0)))
        (println (format "Updated:       %d" (get counts :updated 0)))))
    (println (format "Skipped:       %d" (get counts :skipped 0)))
    (println (format "Failed:        %d" (get counts :failed 0)))
    (println (format "Metadata rows: %d" (get counts :metadata-rows 0)))))

(defn- open-database
  [db-path {:keys [no-migrate dry-run]}]
  (cond
    (and dry-run (not (.exists (File. db-path))))
    nil

    dry-run
    (let [db (sqlite/readonly-datasource db-path)]
      (when (sqlite/schema-present? db) db))

    :else
    (do
      (when-not no-migrate
        (sqlite/migrate! db-path))
      (let [db (sqlite/datasource db-path)]
        (when-not (sqlite/schema-present? db)
          (throw (ex-info (str "Database " db-path
                               " has no images table; run without --no-migrate to create it")
                          {:type ::missing-schema :database db-path})))
        db))))

(defn- import-paths
  [{:keys [recursive mode verbose] :as options} arguments]
  (let [db-path (sqlite/database-path (:database options))
        dry-run? (:dry-run options)
        discovered (paths/discover arguments {:recursive? recursive})
        files (:files discovered)
        discovery-errors (:errors discovered)]
    (try
      (let [db (open-database db-path options)
            identities (collect-identities files)
            by-id (:by-id identities)
            identity-errors (:errors identities)
            {:keys [unique duplicates]} (split-duplicates {:by-id by-id})
            failures (concat
                       (map discovery-failure discovery-errors)
                       (map #(assoc % :status :failed) identity-errors)
                       (map #(assoc % :status :failed) duplicates))
            results (mapv (fn [{:keys [file]}]
                            (let [result (import-file db mode file dry-run?)]
                              (when (= :failed (:status result))
                                (print-failure file (:error result) verbose))
                              result))
                          (sort-by (comp str :file) unique))]
        (doseq [{:keys [file error]} failures]
          (print-failure file error verbose))
        (let [all-results (into results failures)]
          (print-summary all-results dry-run?)
          (if (or (seq failures)
                  (some #(= :failed (:status %)) all-results))
            1
            0)))
      (catch Exception e
        (print-failure db-path e verbose)
        1))))

(defn run
  "Run the importer and return a process exit code."
  [args]
  (let [{:keys [options arguments errors summary]} (parse-opts args cli-options)]
    (cond
      (:help options)
      (do
        (print-usage summary)
        0)

      (:version options)
      (do
        (println version)
        0)

      (seq errors)
      (do
        (binding [*out* *err*]
          (doseq [error errors]
            (println error))
          (println)
          (print-usage summary))
        2)

      (empty? arguments)
      (do
        (binding [*out* *err*]
          (println "No paths given.")
          (println)
          (print-usage summary))
        2)

      :else
      (import-paths options arguments))))

(defn -main
  [& args]
  (System/exit (run args)))
