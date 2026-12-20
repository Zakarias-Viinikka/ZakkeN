# complex_state - file guide
Checked 2026-12-20.

State created in one place and touched from many. Only two things, one per file or folder.

- EditingLock.kt: the editing lock flag. withEditingLock serialises "merge a remote letter into the live doc" against editor work.
- page_input_queue/: the page input queue, one file per file of the web mirror. See its own file_guide.md.
- package-info.kt: the folder convention.

Entry points: page_input_queue/PageInputQueueMain.kt, EditingLock.kt.
