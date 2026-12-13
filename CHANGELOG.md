# Change Log

All notable changes to this project will be documented in this file. This
change log follows the conventions of
[keepachangelog.com](http://keepachangelog.com/).

## [Unreleased]

## [0.1.0] - 2026-12-14

### Added

- Import EXIF/IPTC/XMP metadata from JPEG files into the SQLite `photos.db`
  used by `image-lib`, `photo-api`, and `hinh-anh`.
- `insert`, `update`, and `replace` modes for existing images.
- Automatic schema migrations through `image-lib`, with `--no-migrate` as an
  escape hatch.
- Recursive directory discovery, dry-run reporting, per-image transactions,
  and duplicate-id detection.
- Committed JPEG fixtures and unit/integration tests.

### Notes

- Keywords are not imported. They are curated in `hinh-anh` after import.
- The importer writes only to `images` and `image_metadata`.
- This project supersedes `metadata-mongo` for ongoing imports.
