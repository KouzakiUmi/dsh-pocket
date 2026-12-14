---
name: office
description: Create, read, edit and validate Word, PowerPoint and Excel files. Render Office files and PDFs, convert documents or recalculate spreadsheets when the current preset provides the corresponding document tools.
---

# Office tasks

Load `office`, then check the tools exposed in the next step. The stock Standard and PTC presets mount `document_render`, `document_convert` and `document_recalculate`. Cordis and Companion Full omit them, and customized presets can differ. If the required tool is absent, use an available workflow or tell the user which operation the current preset cannot perform.

For an existing PDF, check that the selected Python can import `pypdf`. For Office files, check the relevant module (`docx`, `pptx` or `openpyxl`) before using it.

- Legacy formats: python-docx, python-pptx and openpyxl read OOXML. For a legacy `.doc`, `.ppt` or `.xls`, convert a copy with `document_convert` when available.
- Word: change text inside runs to preserve run formatting. Chinese, Japanese and Korean text needs a `w:eastAsia` font in addition to `run.font.name`.
- PowerPoint: python-pptx cannot measure whether text fits its box. When a renderer is available, render changed slides to check overflow and overlap.
- Excel: openpyxl writes formulas without calculated values. When results must show, recalculate with an available spreadsheet engine or `document_recalculate`. Writing a pandas DataFrame over an existing workbook drops its other sheets, formulas and formatting.

Keep the original file unless the user asks to replace it.
