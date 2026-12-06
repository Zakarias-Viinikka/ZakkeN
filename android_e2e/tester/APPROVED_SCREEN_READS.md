# Approved Screen Reads

- What is read: the page titles on the root screen, via one uiautomator dump (~1.5 s).
- Check: titles shown on screen equal the titles the app's data returns (use the existing pages command / getMenuPages data). A created title is shown, a renamed-away title is gone, no extras appear.
- Why nothing else works: it is the only way to learn whether the list renders what the data says.
- Where: the LAST phase of the bus+nav module, after rename_page. A created page, a renamed page and a vanished old title all exist by then, so no extra world reset and no extra test.
- Approved by the human
