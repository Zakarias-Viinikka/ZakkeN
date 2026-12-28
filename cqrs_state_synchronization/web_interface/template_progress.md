# Templates: progress

## Goal
- Special menu has a "Templates" button that opens the template menu.
- Template menu: pick a template (creates a new page from it, linked at the caret) or go to "Make a template".
- A template has a name, a title pattern and a body.
- Diary template: title pattern `{{date}} {{time}}`, using local time.

## Design
- A template is an ordinary page titled `template: <name>`, kept out of the main menu. It syncs like any page.
- Its first block is the title pattern; the other blocks are the body.
- Pages made from a template are linked at the caret and kept out of the main menu.
- Fill in `{{date}}` and `{{time}}` when the template is used, not when it is saved.

## Steps
- [x] Read the special menu, page creation and routing code
- [x] Settle how templates are stored
- [x] Placeholder filling
- [x] "Make a template" page
- [x] Template menu
- [x] Special menu button
- [ ] Try the diary template

## Open questions
- `create_new_page` doesn't check for an existing title, so using the diary twice in one minute may give two pages with the same name. Is that OK?
