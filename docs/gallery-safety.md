# Gallery UI and external-media boundaries

- The fixed gallery toolbar contains Search and More. Calendar/Range, Filters,
  and Meal Photos sit together; the calendar and filter panels can be folded.
  Long-press a photo for the existing select-all/organize/log-meal actions.
- The gallery journal only changes this app's local marks. An external Android
  gallery can move, edit, delete, or change access to a file; those actions are
  never reversed by My Think. History keeps old entries and flags identities that
  no longer match the last accessible MediaStore snapshot.
- Before organizing or undoing, re-query MediaStore and compare URI, creation
  record, modification time, and size. Unknown identity, mismatched local
  after-state, or unreadable media blocks the complete affected operation; no
  partial journal inverse is written. MediaProvider does not expose a cross-app
  transaction, so this is a check of the latest visible metadata, not a guarantee
  against simultaneous external writes or change invisible in that metadata.
- Recheck the original identity on either side of compressing a selected photo.
  An outdated, inaccessible or legacy batch row with no identity pauses the
  upload. Continuing does not retry completed images, and abandoning pending
  items removes only the local queue (not any original or uploaded image).

## Handset acceptance
1. Browse a recent range, toggle search/calendar/filters, scroll and long-press
   a photo. The bottom selection actions remain visible; back clears selection.
2. In the system gallery, rename/move/edit/delete a file selected for a local
   operation; return without restarting. Verify the warning or refreshed list.
3. Organize two images; edit or remove one externally. Undo must not revert
   either mark. History must still show the original operation and the mismatch.
4. Pause a meal batch, change one pending file externally, then resume. It must
   not upload the replacement. Confirm the abandon prompt preserves originals
   and uploaded entries.

## In-place image labels
Open Gallery → Filters to start/pause the local scan, or choose a bilingual label.
A match is applied to the gallery grid, together with the current date and filters.
Matched counts refer to checked photos in the current date range; multiple
labels can refer to the same photo. Order by local use, count, or English name.
Pinned top/bottom labels override that order. The label table and usage stay
on the device. The shared model cache preserves labels across updates and only
re-runs the model when identity/version changes or the prior read failed.

## Windows album (read-only media)

Gallery opens **手机相册** as before. Tap **电脑相册** on the same Wi-Fi
as the Windows viewer. No URL or local media permission is needed to browse
the PC. For the first connection tap **开始配对**; only approve on Windows
if the two eight-character codes match. Windows chooses the shared folder.
If discovery fails, tap **扫码** and point at the Windows album QR, or paste
the PC's private IPv4:port or HTTPS origin and tap **直连**. Scanning runs
locally with the optional camera permission. It accepts only a private HTTPS
address and checks the same route and identity as manual entry. Scanning
never opens a browser, saves camera frames, or grants trust.

Once validated on this Wi-Fi, a submitted address is remembered privately
before connecting, even if the PC is offline or pairing fails. It is filled in
automatically on the next visit. Only on-link, non-broadcast addresses can be
contacted. If the PC moved, discovery can locate the paired PC by its identity;
the certificate must still match.
After connecting, **⋯ → 连接与诊断** reopens connection tools.
**一键诊断** checks the visible Wi-Fi/VPN state, mDNS and UDP separately, then
the entered, remembered or discovered target. The reachability hint is not a
definitive ICMP ping; TCP and pinned HTTPS checks still run. A new connection
waits for **开始配对**; a saved pairing can verify access to the album.
**日志 → 复制日志** copies this attempt, including private network addresses
and a certificate fingerprint prefix, not credentials, codes or photo paths.
No IP ranges are scanned and the app does not change VPN settings.

For a scanned, typed or remembered on-link address only, Android can reject
explicit Wi-Fi binding while a VPN is active. On a permission-denied socket
error, the phone retries only the anonymous HTTPS info check once through
the default route, respecting the VPN, without an HTTP proxy. Discovery stays
on Wi-Fi. No fallback occurs for timeouts, certificate, protocol or HTTP errors.
The selected route is logged. Subsequent requests still require a matched
certificate, the same physical Wi-Fi address and prefix, and the same default
network. A cellular-only default is ineligible. Refresh after a network change.

The phone keeps the comparison code visible during the 45-second pairing
window. A saved grant is not proof that any thumbnails were returned. The
read-only list distinguishes indexing in progress, index failure, an empty
response and a populated grid. While indexing, it retries the first page
for up to five minutes, only while this view stays open. Use **刷新** to
check again. An older desktop reporting zero rows cannot distinguish a
missing index from an empty folder. The diagnostic log includes the request
stage, returned count, total and index state, never a picture ID or cursor.

- Discovery runs only in the PC view, using Android NSD and a subnet
  broadcast on private Wi-Fi. The Android app targets API 35. Revisit
  local-network permissions before raising the target to API 37.
- Discovery is not authentication. Only an anonymous info request can use a
  new self-signed certificate. The comparison binds the leaf fingerprint
  and a fresh phone nonce. Subsequent HTTPS requests pin the certificate.
  A device credential persists in private app preferences (backup disabled).
- Results load in pages of 60; tap an image to inspect its thumbnail.
  The app keeps a bounded in-memory cache only. It does not request originals,
  synchronize, upload, delete, or add PC images to the phone's local catalog.
- Use **刷新** after reconnecting; **⋯ → 忘记地址** clears an unpaired
  address, and **⋯ → 解除配对** clears both the address and the saved
  credential. Revoke on Windows to invalidate the token itself.

Handset check: confirm the unpaired and offline states, reject a pairing,
pair again, scroll past 60 thumbnails, back out to the unchanged phone grid,
reopen without pairing, then revoke on Windows and refresh. Use test images.

## Filtering one paired Windows folder

Choose a folder (for example **手机图片**) on **电脑相册**, then tap **筛选**.
For a single folder with the review view open, use **浏览照片** first.
Select one value per dimension and tap **应用**. Counts in the dialog
describe individual options across the whole folder; the result count
is the intersection. Search within long option lists locally. Tap **×** on
a chip to remove just one condition, **清空** on the grid to start over,
or **修改筛选** on an empty intersection. **刷新** reloads the current
filtered list from its first page. Changing folder resets all conditions.

- Options come from the Windows server, not the loaded page. File month
  refers to modification time. Camera model and capture-first month need a
  separate opt-in on Windows and its local metadata scan. Missing capture
  dates fall back to file dates. **类型·推测** is a heuristic, not a reviewed
  label. Existing semantic search is separate and replaces filters.
- **GET /v1/facets** and **GET /v1/folders/{id}/facets** receive the same
  pinned credential as the corresponding photo list. A missing endpoint
  (404) leaves old Windows browsers usable. Conditions use opaque IDs and
  the same folder's **photos** cursor; filtered pages must echo the exact
  **appliedFilters**, including empty results. No original image, location,
  face data, classification database or local filename is requested.
- Handset check: switch between two approved directories, apply two filters
  spanning more than 60 results, scroll, refresh, remove one condition, test
  an empty intersection, clear it, and revoke the selected directory on
  Windows. Check that old thumbnails and cursors cannot follow a switch.

## Browsing paired previews

- Both **浏览照片** and **按分类看** use a continuous grid. Pinch to choose
  2–6 columns or drag the right edge to scrub the loaded results. Network
  cursors still bound requests, not the number of photos you can swipe past.
- Tap a tile to use the phone gallery's full-screen viewer. Pinch up to 8×
  or double tap to zoom, pan while enlarged, and swipe horizontally at
  fitted size. Back reveals the last viewed tile. A failed read can be retried.
- The source is still an authorized in-memory preview, not the PC original.
  Zoom does not fetch more detail. No automatic file transfer or edit.
- In a classification, open a photo and use **复核** for the existing editor.
  Tapping the image there opens the same viewer without discarding your edits.
  For a batch, tap **多选** or hold a tile, then tap photos to select up to
  100 across the continuous grid. **批量复核** can set a category and add or
  remove particular fine tags without touching other tags. Review the
  selected changes and choose **确认写回** to save; cancel writes nothing.
  Each write has its own revision check. A lost response triggers one
  read-back, not a repeated write. Check partial results; changed records or
  uncertain writes require a fresh review. The paired computer must be online.
- Check with a filtered list of >120 synthetic pictures: cross both cursor
  boundaries in full screen, back out, and change density. Repeat with
  classified photos. Revoke the grant or background the app while loading;
  a late image must not replace the current session.

## Reviewing labels on a paired Windows album

**电脑相册** can open grouped cards automatically for a single folder with a
review grant. Multiple folders open in browse mode; **按分类看** appears only
for the primary scope. The original **浏览照片** list remains available. Version 177
remembers an explicit choice of view, not the old review flag, not the photos.
Older or ungranted desktops still open the ordinary album. Review continues
to require pinned Wi-Fi pairing plus the explicit Windows-side scope.

- Classification cards use the human choice first, then the AI draft. A
  missing or uncertain suggestion stays separate from **未检出**. Counts are
  computed from complete, deduplicated metadata; matching duplicate numbers
  share one decision. No preview is requested until a group is opened.
- **待确认** includes items with and without AI suggestions.
  **采用草稿** copies suggestions only into the current edit;
  choose one coarse group, any number of fine labels, then press **确认**.
- The app reads the current queue/detail on return and refreshes it every
  15 seconds while open. Review thumbnails and edits live in memory only.
  The review window is secure to keep previews out of recent-task snapshots.
- Only explicit confirmation sends a revision, group and label keys to the
  paired computer. A write with an uncertain response is read back, not
  silently resubmitted. A newer decision blocks overwrite and leaves local
  choices visible. Returning to the list asks before abandoning changes.
- Handset check with synthetic images: pair, browse, open review, inspect and
  accept or change a draft; confirm one, check progress and Windows result.
  Edit another on Windows before submitting on the phone; verify conflict
  protection. Revoke access, resume, and test the ordinary photo fallback.

## Offline phone review and deliberate LAN export

- Phone album: long-press and select photos, then **复核** → **仅存手机**.
  This is distinct from ordinary free-text tags. The app uses the same
  categories and fine-label editor as PC review; unselected labels survive.
  **⋯ → 手机复核箱** filters unreviewed, pending or sent photos. **整理 →
  撤下手机复核** removes only local review records, not pictures or PC copies.
- Decisions are stored in a separate app-private no-backup database. Same-byte
  copies share a decision; permission or MediaStore changes do not rebind it
  to another photo. Hidden, archived, trashed or inaccessible rows stay out of
  the transfer. A denied or failed transfer does not clear the pending state.
- **电脑相册 → 文件互传 → 发送手机复核标签 → 选择待发批次 → 核对 → 仅发标签** uses the existing paired
  LAN transfer. Batches start unchecked. Select the desired batches, review
  the count and confirm. The file contains only lowercase SHA-256 of each accessible
  image stream, its size, category and standard fine labels. No filenames,
  camera metadata, local identifiers, notes, thumbnail bytes or original photo
  files are sent. Review tags themselves may be sensitive: the JSON remains
  in the selected computer's receive directory until removed by the user.
- **已发** means the bytes of the packet were acknowledged, not that any label
  was imported. On Window use **管理共享相册 → 导入手机复核标签**, pick the packet
  and a local originals folder, check details, then confirm. An absent copy,
  resized image or redacted metadata can prevent an exact match. Existing
  decisions are not overwritten. Retry with the same packet or explicitly
  save the phone review again to requeue it. One packet holds up to 5,000
  decisions; each source image must be at most 256 MiB.
