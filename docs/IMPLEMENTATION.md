# Implementation notes

## The path of a page

1. **What is printed** becomes a bitmap: a PDF page rendered by `PdfRenderer`
   at 203 dpi (A4 is 1678 × 2374 dots, as CUPS sizes it for the CUPS driver),
   or an image fitted to an A4 sheet, turned a quarter when it is wider than
   tall (`Pages`).
2. **Grey to dots**: luma over white, then Floyd-Steinberg error diffusion to
   one bit a dot, 1 = black, leftmost dot in the high bit (`Dither`).
3. **The page in XPP**, as `rastertopagxpp.c` writes it: init
   (`10 FF FE 01` + 12 zeros), density (`10 FF 10 00 n`), GS v 0 blocks of at
   most 255 rows (the height is one byte), feed `1B 4A 50`, end `10 FF FE 45`
   (`Xpp`). A page at a time: one is about 16 MB as a bitmap.
4. **To the printer**: the first bulk OUT endpoint of an interface of the USB
   printer class (7), in pieces of 16 KB (`UsbPrinter`), as `/dev/usb/lp`
   does on a computer.

Rows are as wide as the page (210 bytes for A4), not the head's 216: the CUPS
driver sends them so, and that is what was verified on the printer.

## Two ways in

- `FooprintService`, Android's print framework: any application's "Print"
  hands over a PDF. The printer is offered for A4, 203 dpi, monochrome, no
  margins. A `PrintJob` is only touched on the main thread; cancellation is
  kept in a set the printing thread reads, and takes effect between pages.
- `MainActivity`: a file chosen (`ACTION_OPEN_DOCUMENT`), or shared
  (`ACTION_SEND`, `ACTION_VIEW`), a test page, the darkness.

USB permission: plugging the printer in offers the application (manifest
filter on the printer class), which grants it; otherwise it is asked for the
first time something is printed.

## Not done

- Bluetooth: the A40 has it, but only USB was verified with this protocol.
- Paper other than A4.
