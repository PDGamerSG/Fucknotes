# Research for the document editor (lead's digest)

Ranked needs: instant typing/undo/autosave; paste with options; fonts, sizes, colours, sub/superscript; styles; multi-level
lists and checklists; alignment and spacing; pictures (resize, crop, wrap); tables; page setup, headers/footers, page numbers;
find/replace, outline, zoom, word count; links; PDF and DOCX out. Then: DOCX in, contents table, slash menu and Markdown
shortcuts, equations, footnotes, captions, code/callouts, format painter, templates, focus mode. Word on Android is weak
exactly at contents tables, captions, style editing and long documents: be good there. No lag at 200 pages and 100 pictures.

## Defaults (Word today)
Normal 12 Aptos, after 8 pt, line 1.16. Title 28 tracking -0.5, before 0 after 4, line 1. Subtitle 14 #595959 tracking 0.75.
H1 20 #0F4761 18/4, H2 16 8/4, H3 14 8/4; not bold; keep with next. Quote centred italic #404040 8/8. Caption 9 italic #0E2841 0/10.
Theme accents 156082 E97132 196B24 0F9ED5 A02B93 4EA72E, link 467886. Margins 1 in, header/footer 0.5 in, A4.
Lists: text at 0.5 in, hanging 0.25 in, +0.5 in a level; bullets disc/circle/square; numbers 1. a. i.; no extra space between items of
one list. Tables: 0.5 pt single line on every cell, padding 5.4 pt left/right and 0 top/bottom, cell text 0 pt after and line 1.0.
Pictures in line. Paste from other apps: keep bold, italic, underline, lists, tables, links, pictures but take font, size and colour from the
caret ("merge"); within the app keep the source; show a small options chip after a paste (keep source / merge / text only).
Our own Normal stays Carlito 11 / 1.15 as already in BuiltInStyles.

## Shortcuts (Windows | Mac)
Strike – | Cmd+Shift+X. Sub Ctrl+Shift+- | Cmd+Shift+-. Super Ctrl+Shift++ | Cmd+Shift++. Size Ctrl/Cmd+Shift+> <.
Align Ctrl/Cmd+L E R J. Bullets Ctrl/Cmd+Shift+L. Indent Ctrl+M, Ctrl+Shift+M | Ctrl+Shift+M, Cmd+Shift+M.
Headings Ctrl+Alt+1-3 | Cmd+Option+1-3. Normal Ctrl/Cmd+Shift+N. Line spacing Ctrl/Cmd+1 5 2. Page break Ctrl/Cmd+Enter.
Find Ctrl/Cmd+F, replace Ctrl+H on both. Copy/paste formatting Ctrl+Alt+C V | Cmd+Option+C V. Paste text Ctrl/Cmd+Shift+V.
Clear formatting Ctrl+Space. Link Ctrl/Cmd+K. Footnote Ctrl+Alt+F | Cmd+Option+F. Comment Ctrl+Alt+M | Cmd+Option+A.
Equation Alt+= | Ctrl+=. Undo/redo Ctrl+Z Y | Cmd+Z, Cmd+Shift+Z, Cmd+Y. Print Ctrl/Cmd+P.

## Fonts: github.com/google/fonts/tree/main/ofl/<folder>, all OFL, about 14.6 MB
Carlito(Calibri) Caladea(Cambria) Arimo(Arial) Tinos(Times New Roman; licence text from github.com/googlefonts/tinos) Cousine(Courier New)
Gelasio(Georgia) Inter Figtree Poppins(R I B BI) Lora JetBrainsMono AtkinsonHyperlegibleNext Caveat PatrickHand ComicRelief(Comic Sans)
Kalam(R B, Latin+Devanagari) NotoSansDevanagari NotoSerifDevanagari. If room: Playfair Display, Dancing Script, Noto Sans Math (equations, 1 MB).
Avoid Merriweather (9 MB), full Noto Sans. Never Microsoft's own fonts. Do not subset (reserved names). Variable fonts work from API 26 and in
Compose Desktop; check bold and italic, and bold inside a PDF, for real.
Keep a document's original font name (Calibri) and substitute only when drawing.

## Toolbar
Office web uses one line with overflow; Docs on tablets a slim bar and a docked Format panel; Pages puts font controls above the keyboard.
One tool row that collapses from the right by priority and never wraps; contextual bar for text, picture or table; outline left; format and
comments right (about 300 dp, closed at first); status bar with page, words, zoom; focus mode. 48 dp targets on touch, 32 dp with a mouse.
With the on-screen keyboard open on a phone the tool row sits above it.
