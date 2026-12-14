# metadata-sqlite

Import EXIF/IPTC/XMP metadata from JPEG files directly into the SQLite
`photos.db` used by `image-lib`, `photo-api`, and `hinh-anh`.

This project replaces the Mongo persistence layer of `metadata-mongo` for
ongoing imports. It does not call the photo API and it does not import
keywords: keywords are curated in `hinh-anh` after import, so writing them
from the file would be misleading.

The one-off full Mongo → SQLite ETL remains
`image-lib.migrate-mongo`.

## Usage

```bash
# One image
lein run -- /home/iain/Pictures/Published/fullsize/2024/01/01-Project/photo.jpg

# Every JPEG directly inside a project directory
lein run -- /home/iain/Pictures/Published/fullsize/2024/01/01-Project

# Every JPEG below a directory
lein run -- --recursive /home/iain/Pictures/Published/fullsize/2024
```

Build a standalone jar:

```bash
lein uberjar
java -jar target/save-meta.jar path...
```

The `bin/save-meta` launcher runs that jar. To install it as a command (if
`~/bin` is on your `PATH`), run these from the project directory:

```bash
mkdir -p "$HOME/bin"
ln -s "$(pwd)/bin/save-meta" "$HOME/bin/save-meta"
save-meta --help
```

Rebuild with `lein uberjar` after updating the project; the launcher will use
the rebuilt jar.

Images must live at `.../yyyy/mm/project/filename.ext`. The year, month and
project come from the directory names; the version is the filename without
its final extension. The image id is `year + month + project + version`.

## Options

```text
save-meta [options] path...

  -d, --database PATH   SQLite database file (default: ~/Pictures/photos.db)
  -r, --recursive       Recurse into directories
  -m, --mode MODE       How to handle existing images: insert, update or replace
      --no-migrate      Do not run migrations; require an existing schema
      --dry-run         Report what would happen without writing
      --verbose         Print stack traces for failures
  -h, --help
  -v, --version
```

The database path can also be set with `DATABASE_PATH`. A leading `~/` in a
path is expanded to the current user's home directory.

## Existing images

| Mode | New image | Existing image |
|---|---|---|
| `insert` (default) | Insert everything | Skip and report as existing |
| `update` | Insert everything | Replace imported metadata; preserve rating, title and caption |
| `replace` | Insert everything | Replace imported metadata and overwrite rating, title and caption |

`insert` is the safe default for adding new photos. Use `update` to refresh
file-derived metadata without losing edits made in `hinh-anh`. Use `replace`
only when the file is authoritative.

## What is written

Only two tables are touched:

- `images`: `id`, `year`, `month`, `project`, `version`, `rating`,
  `object_name`, `caption`
- `image_metadata`: `image_id`, `field`, `value` for the other selected
  metadata fields

`image_keywords`, `keywords`, `keyword_parents`, and `preferences` are never
written.

The following fields get their own `images` column:

| Source | Column |
|---|---|
| `Rating` | `rating` |
| `Object-Name` | `object_name` |
| `Caption-Abstract` | `caption` |

Other selected fields are stored in `image_metadata`, with spaces and `/`
replaced by `-` (for example `Date/Time Original` becomes
`Date-Time-Original`). Blank values are skipped.

`Rating` is read from EXIF/IPTC/XMP. `xmp:Rating` is used when present.

## Schema

Migrations run automatically through `image-lib.migrate/migrate!`. Use
`--no-migrate` when the database must already have the schema, for example in
a read-only or restricted environment.

The connection uses:

```text
jdbc:sqlite:<path>?journal_mode=WAL&busy_timeout=5000&foreign_keys=on
```

`--dry-run` opens an existing database read-only and never creates or
modifies a database file.

## Exit codes

- `0`: every file was imported or skipped successfully
- `1`: at least one file failed; the rest were still processed
- `2`: usage error

Each image is written in its own transaction, so one corrupt file does not
roll back the rest of a batch. Duplicate image ids within one run are reported
and only the first file is imported.

## Backup advice

Before a large import, take a snapshot:

```bash
sqlite3 ~/Pictures/photos.db "VACUUM INTO '/tmp/photos-backup.db'"
```

## Development

```bash
lein test
```

The integration tests use small committed JPEG fixtures under
`test/fixtures/photos/`. They have known EXIF/IPTC/XMP values and do not depend
on files outside the repository.
