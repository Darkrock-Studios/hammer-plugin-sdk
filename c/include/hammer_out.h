// Output for Hammer plugins: a buffer that grows with hammer_must_alloc, and writers for text,
// numbers, and JSON strings. Include it after hammer.h, which HAMMER_IMPLEMENTATION applies to as well.
//
//   static HammerBuffer out;
//   out = (HammerBuffer){0}; // at the start of each export, after hammer_alloc_reset()
//   hammer_put_text(&out, "{\"count\":");
//   hammer_put_int(&out, 12);
//   hammer_put_char(&out, '}');
//   extism_output_buf(out.data, out.length);
//
// A buffer lives in hammer_alloc's memory, so one kept between exports must be zeroed before reuse.
// Growing it moves its data, so hold offsets into it rather than pointers. To undo what was written
// since a mark, set length back to the mark. When memory runs out, every writer calls hammer_fail with
// HAMMER_OUT_OF_MEMORY.
#ifndef HAMMER_OUT_H
#define HAMMER_OUT_H

#include "hammer.h"

// Output so far: length bytes at data, with room for capacity. A zeroed one, (HammerBuffer){0}, is empty
// and ready to write to.
typedef struct {
  char *data;
  uint64_t length;
  uint64_t capacity;
} HammerBuffer;

// Makes room for extra more bytes, for writing straight to data + length and then adding what was written to
// length. Capacity doubles, from 4096; growing copies to new memory, leaving the old unused until the next
// reset.
void hammer_reserve(HammerBuffer *buffer, uint64_t extra);
// Appends length bytes of text as they are.
void hammer_put(HammerBuffer *buffer, const char *text, uint64_t length);
// Appends a NUL-terminated string as it is.
void hammer_put_text(HammerBuffer *buffer, const char *text);
// Appends one byte as it is.
void hammer_put_char(HammerBuffer *buffer, char c);
// Appends n in decimal, with a - when negative.
void hammer_put_int(HammerBuffer *buffer, int64_t n);
// Appends length bytes of text as a quoted JSON string, escaping ", \, and control characters. text is
// decoded: raw contents from hammer_json_string would be escaped twice.
void hammer_put_json_string(HammerBuffer *buffer, const char *text, uint64_t length);
// Appends length bytes of text as it should read in Markdown, such as a name or a message on an action's
// page, with what would format it escaped: \ * _ ` [ ] < > # | ~ = anywhere, and at the start of a line,
// after any spaces or tabs, a - or +, or the . or ) after a number, which would start a list. text is
// decoded, not a JSON string's raw contents. The Kotlin kit's markdownText and the Rust kit's markdown_text
// escape the same way.
//
//   hammer_put_text(&markdown, "- ");
//   hammer_put_markdown_text(&markdown, name, name_length); // "*Interlude*" keeps its asterisks
void hammer_put_markdown_text(HammerBuffer *buffer, const char *text, uint64_t length);
// The buffer's text with a 0 after it, which is not counted in its length, for passing to a function that
// takes a C string, such as hammer_call or hammer_progress.
const char *hammer_terminated(HammerBuffer *buffer);

#ifdef HAMMER_IMPLEMENTATION
void hammer_reserve(HammerBuffer *buffer, uint64_t extra) {
  if (buffer->length + extra <= buffer->capacity) return;
  uint64_t capacity = buffer->capacity ? buffer->capacity * 2 : 4096;
  while (capacity < buffer->length + extra) capacity *= 2;
  char *data = hammer_must_alloc(capacity);
  if (buffer->length) memcpy(data, buffer->data, buffer->length);
  buffer->data = data;
  buffer->capacity = capacity;
}

void hammer_put(HammerBuffer *buffer, const char *text, uint64_t length) {
  hammer_reserve(buffer, length);
  memcpy(buffer->data + buffer->length, text, length);
  buffer->length += length;
}

void hammer_put_text(HammerBuffer *buffer, const char *text) { hammer_put(buffer, text, strlen(text)); }

void hammer_put_char(HammerBuffer *buffer, char c) { hammer_put(buffer, &c, 1); }

void hammer_put_int(HammerBuffer *buffer, int64_t n) {
  char digits[20];
  int length = 0;
  uint64_t magnitude = n < 0 ? 0 - (uint64_t)n : (uint64_t)n;
  do {
    digits[length++] = (char)('0' + magnitude % 10);
    magnitude /= 10;
  } while (magnitude);
  if (n < 0) hammer_put_char(buffer, '-');
  while (length) hammer_put_char(buffer, digits[--length]);
}

void hammer_put_markdown_text(HammerBuffer *buffer, const char *text, uint64_t length) {
  int line_start = 1;
  for (uint64_t i = 0; i < length; i++) {
    char c = text[i];
    if (line_start && c >= '0' && c <= '9') {
      uint64_t end = i;
      while (end < length && text[end] >= '0' && text[end] <= '9') end++;
      if (end < length && (text[end] == '.' || text[end] == ')')) {
        hammer_put(buffer, text + i, end - i);
        hammer_put_char(buffer, '\\');
        hammer_put_char(buffer, text[end]);
        i = end;
        line_start = 0;
        continue;
      }
    }
    int formats = c == '\\' || c == '*' || c == '_' || c == '`' || c == '[' || c == ']' || c == '<' || c == '>' || c == '#' ||
                  c == '|' || c == '~' || c == '=';
    if (formats || (line_start && (c == '-' || c == '+'))) hammer_put_char(buffer, '\\');
    hammer_put_char(buffer, c);
    line_start = c == '\n' || (line_start && (c == ' ' || c == '\t'));
  }
}

void hammer_put_json_string(HammerBuffer *buffer, const char *text, uint64_t length) {
  static const char hex[] = "0123456789abcdef";
  hammer_put_char(buffer, '"');
  for (uint64_t i = 0; i < length; i++) {
    unsigned char c = (unsigned char)text[i];
    if (c == '"' || c == '\\') {
      hammer_put_char(buffer, '\\');
      hammer_put_char(buffer, (char)c);
    } else if (c < 0x20) {
      hammer_put_text(buffer, "\\u00");
      hammer_put_char(buffer, hex[c >> 4]);
      hammer_put_char(buffer, hex[c & 15]);
    } else {
      hammer_put_char(buffer, (char)c);
    }
  }
  hammer_put_char(buffer, '"');
}

const char *hammer_terminated(HammerBuffer *buffer) {
  hammer_reserve(buffer, 1);
  buffer->data[buffer->length] = 0;
  return buffer->data;
}
#endif // HAMMER_IMPLEMENTATION

#endif // HAMMER_OUT_H
