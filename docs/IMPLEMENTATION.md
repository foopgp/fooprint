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
4. **To the printer** (`Ports`):
   - **USB**: the first bulk OUT endpoint of an interface of the USB printer
     class (7), the page in one piece cut into 16 KB transfers, as
     `/dev/usb/lp` does on a computer. USB holds the sender back.
   - **Bluetooth**: a serial link (RFCOMM, the serial port profile, or
     channel 1 when the profile is not announced), as bitrate16/peripage-python
     connects. Nothing holds the sender back there, so the page goes as
     peripage-python sends it: an init before each block, then the rows one
     at a time, 10 ms apart (`Xpp.pieces`). About 24 s for an A4 page.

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

Bluetooth printers are the devices paired in the system's settings whose
class is imaging, or whose name says PeriPage, A40 or Munbyn. Android 12 and
later ask for "nearby devices" (`BLUETOOTH_CONNECT`) first: the application
asks when it opens; the print service, which cannot ask, then lists them.

## Not done

- Bluetooth pacing tuned on the printer: 10 ms a row is peripage-python's
  figure, for smaller printers.
- Paper other than A4.
