// Hammer's plugin kit for C, on top of Extism's C PDK (extism-pdk.h).
//
// In exactly one source file, define HAMMER_IMPLEMENTATION before including this header, and include this
// one first. It applies to every kit header included after it: hammer.h, hammer_out.h, and
// hammer_diagnose.h define their functions in that file, and hammer_diagnose.h its export. The other
// headers' functions are static inline, or static in hammer_test.h. It also defines EXTISM_IMPLEMENTATION,
// so don't define that yourself. Without EXTISM_USE_LIBC, it also provides the memset, memcpy, and strlen
// that clang expects even from freestanding code; nothing else of libc is there.
//
// With HAMMER_NATIVE defined, as c/test.sh does, a plugin compiles for the machine building it instead,
// with libc and without Extism, so its logic can be unit tested natively (see hammer_test.h). Only memory,
// hammer_fail, resources, and what builds on them are there: no operations or cache, and hammer_progress
// does nothing. Put an export written with EXTISM_EXPORTED_FUNCTION inside #ifndef HAMMER_NATIVE, and what
// is to be tested in functions it calls.
//
// The rest of the kit: hammer_json.h reads JSON, hammer_out.h writes output, hammer_text.h finds
// words in UTF-8 text, hammer_image.h finds image references in Markdown and reads and adds an image's
// bytes, hammer_base64.h decodes an export's images and encodes bytes, hammer_archive.h writes an archive
// exporter's reply, hammer_action.h reads an `action` export's request and writes its replies, and
// hammer_diagnose.h does a `diagnose` export's reading and writing.
//
// Each includes the kit headers it needs. hammer_json.h and hammer_base64.h need none, and the rest include
// this one, and also:
//
// - hammer_text.h: hammer_word_classes.h.
// - hammer_archive.h: hammer_base64.h and hammer_out.h.
// - hammer_image.h, hammer_action.h, and hammer_diagnose.h: hammer_json.h, hammer_out.h, and hammer_text.h.
//
// There is no malloc: hammer_alloc gives out memory that lasts for one call. An export a plugin writes
// resets it first, then reads its input into fresh memory:
//
//   int32_t EXTISM_EXPORTED_FUNCTION(export) {
//     hammer_alloc_reset();
//     uint64_t size = extism_input_length();
//     char *input = hammer_must_alloc(size);
//     extism_load_input(0, input, size);
//     ...
//     extism_output_buf(out.data, out.length);
//     return 0;
//   }
//
// The reset gives out again what pointers from an earlier call point at, so clear static pointers and zero
// static HammerBuffers after it. hammer_alloc_keep keeps what later calls need, such as a resource.
//
// An export returns 0. To fail, it sets an error with extism_error_set_buf_from_sz and returns 1, or calls
// hammer_fail, which does not return.
//
// What a plugin needs from extism-pdk.h, none of it in a native build:
//
// - ExtismHandle: a block of Extism's memory, outside the module's own; 0 is no block.
// - EXTISM_EXPORTED_FUNCTION(name): declares an export, which Hammer calls by name.
// - extism_input_length(), extism_load_input(offset, to, n): the request's length in bytes, and n of its
//   bytes from offset on, copied to `to`.
// - extism_output_buf(from, n): sets the export's output to n bytes.
// - extism_error_set_buf_from_sz(message): sets the export's error, for it to return 1 after.
// - extism_length(handle), extism_load_from_handle(handle, offset, to, n), extism_free(handle): a handle's
//   length in bytes, n of its bytes copied to `to`, and freeing it. hammer_reply_read does all three for an
//   operation's reply; hammer_cache_read shows them.
//
// Exports a plugin can provide, at most one of each: with two actions, the one `action` export tells them
// apart by name, and so do the others. Each is also given "locale": the UI's BCP 47 tag, such as "fr-CA", or
// null, for replying in the user's language. The manifest's and settings' words are translated by
// Hammer itself, from the package's locales/<tag>.toml.
//
//   export  Renders every export format in the manifest. Input is JSON:
//           {"format": "<id>", "projectName": "...", "language": "en", "topLevelAsChapters": true,
//            "chapters": [{"name": "...", "scenes": ["<markdown>", ...], "prose": []}],
//            "images": [], "coverImageId": null, "settings": {"<key>": <value>, ...}}
//           A format whose manifest entry says `input = "prose"` gets each scene in `prose`
//           instead, as the host parsed it: an array of blocks per scene, each block with a "type"
//           of paragraph, blank, image, heading, list, quote, code, rule, or table. Text comes in
//           spans: {"text": "...", "italic": true}, with bold, strikethrough, code, and link
//           likewise left out when unset. hammer_json.h reads either form. Output is the file's
//           bytes, or with `output = "archive"`, {"files": [{"path": "a.md", "text": "..."},
//           {"path": "b.bin", "content": "<base64>"}, {"path": "images/5.png", "image": 5}]}, at
//           least one, which Hammer zips in order: each has exactly one of text, content, or image
//           (the id of one of "images", whose bytes Hammer writes), and a unique relative path with
//           `/` between non-empty segments, none `.` or `..`, and no `\`. hammer_archive.h writes it.
//           A format whose manifest entry says `images = true` gets in "images" each project image
//           the story refers to whose file Hammer could read, sorted by id: {"id": 5, "name":
//           "Map", "extension": "png", "mimeType": "image/png", "content": "<base64>"}, with
//           "mimeType" application/octet-stream for an extension Hammer does not know, and
//           "content" for hammer_base64.h to decode. Its prose has a line holding only an image as
//           {"type": "image", "id": 5, "name": "Map"}, plus "width" (1 to 100, a percentage of the
//           text width) and "align" ("left" or "right") when the author laid it out, which
//           hammer_image_block_layout reads, and its markdown as ![image](hammer://image/5), or
//           with a layout ![image](hammer://image/5?w=50&align=left), which hammer_image.h reads;
//           either id is looked up in
//           "images". An image inside a line, or one whose file could not be read, is its name as
//           text, never a block. With `cover = true` as well, the cover is among them and
//           "coverImageId" is its id, or null when there is none. Other formats get [] and null,
//           and an image in prose as a paragraph of its name. An older Hammer leaves out "images"
//           and "coverImageId", so hammer_json_find returns 0: treat a missing key as [] or null.
//           Raise [limits] memory for images.
//   action  Runs an action the manifest declares under [[actions]], from the menu of a screen in
//           its `places` (project, scene, note, entry, event). Input is JSON:
//           {"action": "<name>", "project": "<name>", "settings": {...}, "input": {...},
//            "context": {"place": "scene", "id": 12}, "button": null, "changed": null,
//            "state": null, "resumed": false}. "context" is the screen and the id of the item it
//           shows (null on the project's). The first call has no button, and "input" has a value for
//           each of the action's [[actions.field]]s. "changed" is the key of the on_change field whose
//           change made the call, which has no button either. Output is a reply object, every key optional:
//           {"page": {"title": "...", "markdown": "...", "fields": [...], "buttons": [...],
//           "state": ...}, "message": "...", "errors": {"<field>": "..."},
//           "open": {"place": "entry", "id": 12}}. A page is shown in the action's dialog; pressing
//           one of its buttons calls the action again with the button's id, the page's values as
//           "input", and the page's "state". A message is shown briefly. "errors" keep the user on
//           the page they were on, "open" ends the action and goes to an item, and a reply with none
//           of page, errors, or open, or no output at all, ends it, or, after a change call, leaves the
//           page as it was. hammer_action.h reads the request
//           and writes replies. Report progress on a long run with hammer_progress.
//   command Answers one line of standard input to a command the manifest declares under
//           [[commands]]. Input is JSON: {"command": "<name>", "args": [...], "settings": {...},
//           "line": "..."}. Output, if any, is written as one line of standard output. The kit has no
//           helper for it: read the request with hammer_json.h.
//   diagnose Checks paragraphs the editor sends for a check the manifest declares under
//           [[diagnostics]]. Input is JSON: {"diagnostics": "<name>", "paragraphs": ["...", ...],
//           "language": "en" or null, "settings": {...}}, paragraphs as plain text. Output is
//           {"diagnostics": [{"paragraph": 0, "start": 4, "end": 11, "message": "...",
//           "fixes": ["..."]}]}, start and end being UTF-8 byte offsets into the paragraph. A fix is a
//           replacement, shown as itself, or {"replacement": "", "label": "Remove “the”"} where the
//           replacement alone would not say what it does. A diagnostic with "severity": "suggestion" is
//           something the user may want to change rather than a mistake. hammer_diagnose.h does both.
#ifndef HAMMER_H
#define HAMMER_H

#ifdef HAMMER_NATIVE
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#else
#ifdef HAMMER_IMPLEMENTATION
#define EXTISM_IMPLEMENTATION
#endif
#include "extism-pdk.h"
#endif

// The host API version this header targets; the manifest's `api` must match.
#define HAMMER_API_VERSION 1

// The SDK release these headers are from, for a plugin that keeps a copy of them.
#define HAMMER_KIT_VERSION "1.1.0"

// What hammer_must_alloc reports; define it before including this header to say it for your plugin:
//
//   #define HAMMER_OUT_OF_MEMORY "The story is too long for a style report"
#ifndef HAMMER_OUT_OF_MEMORY
#define HAMMER_OUT_OF_MEMORY "The plugin ran out of memory"
#endif

// Reports how far an action has got: fraction from 0 to 1, sent to the thousandth, or negative when not
// known, and a line saying what it is doing, or 0, cut short, between characters, when long. Hammer shows
// it while the action runs. When the user has stopped the run, the call does not return: the action ends
// there. Does nothing outside an action or in a native build, and uses none of hammer_alloc's memory.
//
//   hammer_progress((double)i / (double)scene_count, "Reading scenes");
void hammer_progress(double fraction, const char *message);

// Scratch memory from the top of the module's linear memory, grown as needed, each block aligned to 8
// bytes. Nothing is freed on its own: call hammer_alloc_reset() at the start of each export to reuse it. A
// reset goes back to the last hammer_alloc_keep, or to the start without one, and what was given out after
// that is given out again. hammer_alloc returns 0 when the host's memory limit is reached. Natively the
// memory is one block of 64 MiB, as much as a plugin gets by default.
void *hammer_alloc(uint64_t size);
void hammer_alloc_reset(void);

// Keeps everything hammer_alloc has given out so far, for later calls: resets go back only to here.
// Memory kept is never reused, so keep what later calls need, such as a resource, early in a call.
void hammer_alloc_keep(void);

// Ends the call with message as its error, and does not return. Natively it prints
// "hammer_fail: <message>" to stderr and aborts.
__attribute__((noreturn)) void hammer_fail(const char *message);

// hammer_alloc, or hammer_fail with HAMMER_OUT_OF_MEMORY. All the kit's own allocations use it (buffers, word
// lists, resources, replies, decoded paragraphs), so running out of memory in one ends the call.
void *hammer_must_alloc(uint64_t size);

// Reads a file from the package's resources/ by its path there, such as "words/en.txt", into
// hammer_alloc's memory with a NUL after it, and sets *length. Returns 0 when the package has none by
// that name, or it is empty. Hammer reads it from the package each time, so one used on every call is
// worth keeping with hammer_alloc_keep. Natively, it reads from the directory in HAMMER_RESOURCES,
// which c/test.sh sets to the plugin's resources/.
const char *hammer_resource_load(const char *name, uint64_t *length);

// A resource that is a list, such as a word list, read with hammer_resource_load: its lines, each
// trimmed of spaces, tabs, and a \r, without blank lines and # comments, ending with a 0. Sets *count
// to how many. Returns 0 when the package has no such file, or it is empty. The lines and the list are in
// hammer_alloc's memory, so they last for this call unless kept.
//
//   uint64_t count;
//   const char **fillers = hammer_resource_lines("en/filter-words.txt", &count);
//   if (fillers && hammer_word_in(text, word, fillers)) ...
const char **hammer_resource_lines(const char *name, uint64_t *count);

// A dispatch reply: json_length bytes of JSON at json, {"output": ...} or {"error": ...}, then, for an
// operation whose descriptor (its entry in ops.list) says "bytes": "output", its bytes raw as the body,
// body_length of them at body. body is 0 when the reply has none, as an error never does; an empty body is
// not 0.
typedef struct {
  const char *json;
  uint64_t json_length;
  const unsigned char *body;
  uint64_t body_length;
} HammerReply;

// Splits a dispatch message of length bytes at its first 0x00 into its JSON, before it, and its body,
// after it. JSON never holds a raw 0x00, so the first one ends it; without one there is no body. Both point
// into message: it allocates nothing.
static inline HammerReply hammer_reply_split(const char *message, uint64_t length) {
  HammerReply reply = {message, length, 0, 0};
  for (uint64_t i = 0; i < length; i++) {
    if (message[i] == 0) {
      reply.json_length = i;
      reply.body = (const unsigned char *)message + i + 1;
      reply.body_length = length - i - 1;
      break;
    }
  }
  return reply;
}

#ifndef HAMMER_NATIVE

// Raw progress report: a handle to {"fraction": 0.5, "message": "..."}, either key optional. Use
// hammer_progress instead.
EXTISM_IMPORT_USER("hammer_progress")
extern void hammer_progress_report(ExtismHandle report);

// Raw resource access: a handle to the resource the handle name names, or 0 when there is none. Use
// hammer_resource_load instead.
EXTISM_IMPORT_USER("hammer_resource")
extern ExtismHandle hammer_resource(ExtismHandle name);

// Raw dispatch: request is a handle to {"operation": "<name>", "input": {...}}, and the result one to the
// reply. Either may have a body: a 0x00 after the JSON, then raw bytes. Use hammer_call or
// hammer_call_with_bytes instead.
EXTISM_IMPORT_USER("hammer_dispatch")
extern ExtismHandle hammer_dispatch(ExtismHandle request);

// The largest key and the largest value, in bytes, of the plugin's own cache, which Hammer keeps between
// calls and runs. Keys and values are bytes. Hammer may drop any value at any time: it keeps the most
// recently written, up to a total size, and clears them all when the plugin is installed again or
// uninstalled. Nothing in it is synced or backed up. A call still running on the old version during an
// install may write after the clear, so put a version in keys whose values' format may change.
#define HAMMER_CACHE_MAX_KEY 1024
#define HAMMER_CACHE_MAX_VALUE (1024 * 1024)

// Raw cache access: a handle to the key's value, or 0 when it has none. Use hammer_cache_read instead.
EXTISM_IMPORT_USER("hammer_cache_get")
extern ExtismHandle hammer_cache_get(ExtismHandle key);

// Raw cache access: stores value under key, or removes the key when value is 0, as it is for an empty
// value. A key or value over its limit ends the call with an error. Use hammer_cache_write instead.
EXTISM_IMPORT_USER("hammer_cache_set")
extern void hammer_cache_set(ExtismHandle key, ExtismHandle value);

// Runs a Hammer operation the manifest has permission for. input_json is the operation's input
// object, e.g. {"project":"My Novel","id":12}, copied as given, so it must be valid JSON. Returns a handle
// to the reply, for hammer_reply_read, one of:
//
//   {"output": {...}}
//   {"error": {"kind": "<kind>", "message": "..."}}
//
// The kind is NotFound, InvalidInput, PermissionDenied, Unauthorized (the sync server rejected the stored
// credentials), Busy (Hammer is busy with what the call needs, such as a project that is syncing; try again
// shortly), or Failed.
//
// An operation whose descriptor says "bytes": "output", such as image.bytes, leaves "content" out of the
// JSON and sends it raw after a 0x00. Such an operation needs Hammer 4.1: check ops.list first in a plugin
// that also runs on an older one, where it is NotFound.
ExtismHandle hammer_call(const char *operation, const char *input_json);

// Runs an operation whose descriptor says "bytes": "input", such as image.add.bytes: input_json leaves
// out "content", and length bytes at body follow it raw instead. Returns a handle to the reply, as
// hammer_call does; for any other operation it is InvalidInput. Needs Hammer 4.1: check ops.list first in a
// plugin that also runs on an older one, which has none of these operations and answers any request with a
// body as InvalidInput rather than NotFound.
ExtismHandle hammer_call_with_bytes(const char *operation, const char *input_json, const void *body, uint64_t length);

// Reads a reply handle from hammer_call or hammer_call_with_bytes into hammer_must_alloc's memory, frees the
// handle, and splits the reply with hammer_reply_split. An operation whose descriptor says
// "bytes": "output", such as image.bytes, sends its bytes as the body.
//
//   HammerReply reply = hammer_reply_read(hammer_call("image.bytes", "{\"project\":\"My Novel\",\"id\":3}"));
//   if (!reply.body) hammer_fail("Could not read the image");
HammerReply hammer_reply_read(ExtismHandle reply);

// A handle to the value cached under key, or 0 when there is none or the key is over HAMMER_CACHE_MAX_KEY.
// Free it with extism_free.
//
//   ExtismHandle value = hammer_cache_read("names:1", 7);
//   if (value) {
//     uint64_t size = extism_length(value);
//     char *names = hammer_must_alloc(size);
//     extism_load_from_handle(value, 0, names, size);
//     extism_free(value);
//   }
ExtismHandle hammer_cache_read(const void *key, uint64_t key_length);

// Caches length bytes of value under key, returning 1; an empty value removes it. Returns 0, storing
// nothing, when either is over its limit.
int hammer_cache_write(const void *key, uint64_t key_length, const void *value, uint64_t length);
#endif // HAMMER_NATIVE

#ifdef HAMMER_IMPLEMENTATION
void *hammer_must_alloc(uint64_t size) {
  void *memory = hammer_alloc(size);
  if (!memory) hammer_fail(HAMMER_OUT_OF_MEMORY);
  return memory;
}

const char **hammer_resource_lines(const char *name, uint64_t *count) {
  *count = 0;
  uint64_t length;
  // The loaded file is this call's, so it is cut into lines where it is.
  char *text = (char *)hammer_resource_load(name, &length);
  if (!text) return 0;
  uint64_t most = 1;
  for (uint64_t i = 0; i < length; i++) most += text[i] == '\n';
  const char **lines = hammer_must_alloc((most + 1) * sizeof(*lines));
  char *line = text;
  while (*line) {
    char *end = line;
    while (*end && *end != '\n') end++;
    char *next = *end ? end + 1 : end;
    while (end > line && (end[-1] == '\r' || end[-1] == ' ' || end[-1] == '\t')) end--;
    *end = 0;
    while (*line == ' ' || *line == '\t') line++;
    if (*line && *line != '#') lines[(*count)++] = line;
    line = next;
  }
  lines[*count] = 0;
  return lines;
}

// Internal: how many bytes a progress report has room for.
#define HAMMER_PROGRESS_SIZE 512

// Internal: writes a progress report's JSON to report, which has room for HAMMER_PROGRESS_SIZE bytes, cutting
// a long message; returns its length.
static inline uint64_t hammer_progress_json(char *report, double fraction, const char *message) {
  uint64_t n = 0;
  static const char head[] = "{\"fraction\":";
  for (const char *c = head; *c; c++) report[n++] = *c;
  if (!(fraction >= 0)) { // negative, or NaN
    for (const char *c = "null"; *c; c++) report[n++] = *c;
  } else {
    uint32_t thousandths = fraction >= 1 ? 1000 : (uint32_t)(fraction * 1000);
    report[n++] = (char)('0' + thousandths / 1000);
    report[n++] = '.';
    report[n++] = (char)('0' + thousandths / 100 % 10);
    report[n++] = (char)('0' + thousandths / 10 % 10);
    report[n++] = (char)('0' + thousandths % 10);
  }
  if (message) {
    static const char key[] = ",\"message\":\"";
    for (const char *c = key; *c; c++) report[n++] = *c;
    uint64_t character = n;
    for (const char *c = message; *c; c++) {
      unsigned char b = (unsigned char)*c;
      if ((b & 0xC0) != 0x80) character = n;
      if (n >= HAMMER_PROGRESS_SIZE - 8) {
        n = character; // drops a character only partly written
        break;
      }
      if (b < 0x20) continue;
      if (b == '"' || b == '\\') report[n++] = '\\';
      report[n++] = (char)b;
    }
    report[n++] = '"';
  }
  report[n++] = '}';
  return n;
}

#ifdef HAMMER_NATIVE
// As much as a plugin gets by default.
#define HAMMER_NATIVE_MEMORY (64ull * 1024 * 1024)
static unsigned char *hammer_native_heap;
static uint64_t hammer_native_used;
static uint64_t hammer_native_kept;

void hammer_alloc_reset(void) { hammer_native_used = hammer_native_kept; }

void hammer_alloc_keep(void) { hammer_native_kept = hammer_native_used; }

void *hammer_alloc(uint64_t size) {
  if (!hammer_native_heap) hammer_native_heap = malloc(HAMMER_NATIVE_MEMORY);
  uint64_t at = (hammer_native_used + 7) & ~7ull;
  if (!hammer_native_heap || size > HAMMER_NATIVE_MEMORY - at) return 0;
  hammer_native_used = at + size;
  return hammer_native_heap + at;
}

void hammer_fail(const char *message) {
  fprintf(stderr, "hammer_fail: %s\n", message);
  abort();
}

void hammer_progress(double fraction, const char *message) {
  (void)fraction;
  (void)message;
}

// Whether name stays inside the directory it is looked up in, as Hammer's names under resources/ do.
static int hammer_native_resource_name(const char *name) {
  for (const char *segment = name;;) {
    const char *slash = strchr(segment, '/');
    size_t n = slash ? (size_t)(slash - segment) : strlen(segment);
    if (n == 0 || (n == 1 && segment[0] == '.') || (n == 2 && segment[0] == '.' && segment[1] == '.')) return 0;
    if (!slash) return 1;
    segment = slash + 1;
  }
}

const char *hammer_resource_load(const char *name, uint64_t *length) {
  *length = 0;
  const char *directory = getenv("HAMMER_RESOURCES");
  char path[4096];
  struct stat info;
  if (!directory || !hammer_native_resource_name(name)) return 0;
  if (snprintf(path, sizeof path, "%s/%s", directory, name) >= (int)sizeof path) return 0;
  if (stat(path, &info) != 0 || !S_ISREG(info.st_mode) || info.st_size <= 0) return 0;
  FILE *file = fopen(path, "rb");
  if (!file) return 0;
  long size = (long)info.st_size;
  char *bytes = hammer_must_alloc((uint64_t)size + 1);
  if (fread(bytes, 1, (size_t)size, file) == (size_t)size) {
    bytes[size] = 0;
    *length = (uint64_t)size;
  } else {
    bytes = 0;
  }
  fclose(file);
  return bytes;
}
#else
void hammer_fail(const char *message) {
  extism_error_set_buf_from_sz(message);
  __builtin_trap();
}

#ifndef EXTISM_USE_LIBC
// Without libc, clang still emits calls to these for plain loops and struct copies.
void *memset(void *dest, int c, size_t n) {
  unsigned char *d = dest;
  while (n--) *d++ = (unsigned char)c;
  return dest;
}

void *memcpy(void *dest, const void *src, size_t n) {
  unsigned char *d = dest;
  const unsigned char *s = src;
  while (n--) *d++ = *s++;
  return dest;
}

size_t strlen(const char *s) {
  const char *end = s;
  while (*end) end++;
  return (size_t)(end - s);
}
#endif // EXTISM_USE_LIBC

extern unsigned char __heap_base;
static uintptr_t hammer_heap_top;
static uintptr_t hammer_heap_kept;

void hammer_alloc_reset(void) { hammer_heap_top = hammer_heap_kept ? hammer_heap_kept : (uintptr_t)&__heap_base; }

void hammer_alloc_keep(void) {
  if (hammer_heap_top == 0) hammer_alloc_reset();
  hammer_heap_kept = hammer_heap_top;
}

void *hammer_alloc(uint64_t size) {
  if (hammer_heap_top == 0) hammer_alloc_reset();
  uintptr_t at = (hammer_heap_top + 7) & ~(uintptr_t)7;
  uint64_t end = (uint64_t)at + size;
  uint64_t have = (uint64_t)__builtin_wasm_memory_size(0) * 65536;
  if (end > have && __builtin_wasm_memory_grow(0, (size_t)((end - have + 65535) / 65536)) == (size_t)-1) return 0;
  hammer_heap_top = (uintptr_t)end;
  return (void *)at;
}

void hammer_progress(double fraction, const char *message) {
  // Built on the stack, so reports use none of hammer_alloc's memory.
  char report[HAMMER_PROGRESS_SIZE];
  ExtismHandle handle = extism_alloc_buf(report, hammer_progress_json(report, fraction, message));
  hammer_progress_report(handle);
  extism_free(handle);
}

// The request {"operation":"<operation>","input":<input_json>}, then a 0x00 and the body when has_body
// is set, in one handle.
static ExtismHandle hammer_request(const char *operation, const char *input_json, const void *body, uint64_t body_length,
                                   int has_body) {
  static const char head[] = "{\"operation\":\"";
  static const char middle[] = "\",\"input\":";
  static const char tail[] = "}";
  static const char zero = 0;
  const uint64_t operation_len = extism_strlen(operation);
  const uint64_t input_len = extism_strlen(input_json);
  const uint64_t json_len = sizeof(head) - 1 + operation_len + sizeof(middle) - 1 + input_len + sizeof(tail) - 1;

  ExtismHandle request = extism_alloc(json_len + (has_body ? 1 + body_length : 0));
  uint64_t at = 0;
  extism_store_to_handle(request, at, head, sizeof(head) - 1);
  at += sizeof(head) - 1;
  extism_store_to_handle(request, at, operation, operation_len);
  at += operation_len;
  extism_store_to_handle(request, at, middle, sizeof(middle) - 1);
  at += sizeof(middle) - 1;
  extism_store_to_handle(request, at, input_json, input_len);
  at += input_len;
  extism_store_to_handle(request, at, tail, sizeof(tail) - 1);
  at += sizeof(tail) - 1;
  if (has_body) {
    extism_store_to_handle(request, at, &zero, 1);
    if (body_length) extism_store_to_handle(request, at + 1, body, body_length);
  }
  return request;
}

ExtismHandle hammer_call(const char *operation, const char *input_json) {
  ExtismHandle request = hammer_request(operation, input_json, 0, 0, 0);
  ExtismHandle reply = hammer_dispatch(request);
  extism_free(request);
  return reply;
}

ExtismHandle hammer_call_with_bytes(const char *operation, const char *input_json, const void *body, uint64_t length) {
  ExtismHandle request = hammer_request(operation, input_json, body, length, 1);
  ExtismHandle reply = hammer_dispatch(request);
  extism_free(request);
  return reply;
}

HammerReply hammer_reply_read(ExtismHandle reply) {
  uint64_t length = extism_length(reply);
  char *message = hammer_must_alloc(length);
  extism_load_from_handle(reply, 0, message, length);
  extism_free(reply);
  return hammer_reply_split(message, length);
}

const char *hammer_resource_load(const char *name, uint64_t *length) {
  *length = 0;
  ExtismHandle name_handle = extism_alloc_buf(name, strlen(name));
  ExtismHandle handle = hammer_resource(name_handle);
  extism_free(name_handle);
  if (!handle) return 0;
  uint64_t n = extism_length(handle);
  char *bytes = hammer_must_alloc(n + 1);
  extism_load_from_handle(handle, 0, bytes, n);
  extism_free(handle);
  bytes[n] = 0;
  *length = n;
  return bytes;
}

ExtismHandle hammer_cache_read(const void *key, uint64_t key_length) {
  if (key_length > HAMMER_CACHE_MAX_KEY) return 0;
  ExtismHandle key_handle = extism_alloc_buf(key, key_length);
  ExtismHandle value = hammer_cache_get(key_handle);
  extism_free(key_handle);
  return value;
}

int hammer_cache_write(const void *key, uint64_t key_length, const void *value, uint64_t length) {
  if (key_length > HAMMER_CACHE_MAX_KEY || length > HAMMER_CACHE_MAX_VALUE) return 0;
  ExtismHandle key_handle = extism_alloc_buf(key, key_length);
  ExtismHandle value_handle = extism_alloc_buf(value, length);
  hammer_cache_set(key_handle, value_handle);
  extism_free(key_handle);
  extism_free(value_handle);
  return 1;
}
#endif // HAMMER_NATIVE
#endif // HAMMER_IMPLEMENTATION

#endif // HAMMER_H
