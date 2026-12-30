// A small JSON reader for Hammer plugins: walks a JSON document in place, without allocating. Strings come
// back as their raw contents, escapes included, as pointers into the document.
//
//   HammerJson json;
//   hammer_json_init(&json, text, length);
//   const char *key; uint64_t key_length;
//   if (hammer_json_enter_object(&json)) {
//     while (hammer_json_next_key(&json, &key, &key_length)) {
//       if (hammer_json_key_is(key, key_length, "name")) { ...read the value... }
//       else hammer_json_skip(&json);
//     }
//   }
//
// Every value must be read or skipped before moving on. A malformed document sets `error`, after which
// every read but hammer_json_int's gives nothing, so check it once at the end. To read ahead or go back,
// copy a HammerJson and set its `at`.
#ifndef HAMMER_JSON_H
#define HAMMER_JSON_H

#include <stdint.h>

// A reader over a JSON document. Copy it, or set at, to read ahead or go back.
typedef struct {
  // The document, length bytes of it; it need not end with a NUL.
  const char *text;
  uint64_t length;
  // The byte offset of the next thing to read.
  uint64_t at;
  // Set once the document is found malformed, or a value is not of the type asked for.
  int error;
} HammerJson;

// Starts json at the first of length bytes of text.
static inline void hammer_json_init(HammerJson *json, const char *text, uint64_t length) {
  json->text = text;
  json->length = length;
  json->at = 0;
  json->error = 0;
}

// Moves past whitespace. The readers are built on this, hammer_json_expect, and hammer_json_hex.
static inline void hammer_json_space(HammerJson *json) {
  while (json->at < json->length) {
    char c = json->text[json->at];
    if (c != ' ' && c != '\n' && c != '\r' && c != '\t') break;
    json->at++;
  }
}

// The first character of the next value: '{', '[', '"', 't', 'f', 'n', or a digit or '-'; 0 at the end or
// after an error. Moves past whitespace only, so it tells a value's type before reading it.
static inline char hammer_json_peek(HammerJson *json) {
  hammer_json_space(json);
  return json->error || json->at >= json->length ? 0 : json->text[json->at];
}

// Moves past whitespace and then the character c; when something else is there, sets `error` and returns 0.
static inline int hammer_json_expect(HammerJson *json, char c) {
  if (hammer_json_peek(json) != c) {
    json->error = 1;
    return 0;
  }
  json->at++;
  return 1;
}

// Reads a string, giving its contents as they appear, escapes included, as a pointer into the document with
// no NUL after them; see hammer_json_unescape. Sets `error` and returns 0 when the next value is not a string.
static inline int hammer_json_string(HammerJson *json, const char **raw, uint64_t *raw_length) {
  if (!hammer_json_expect(json, '"')) return 0;
  uint64_t start = json->at;
  while (json->at < json->length && json->text[json->at] != '"') {
    json->at += json->text[json->at] == '\\' ? 2 : 1;
  }
  if (json->at >= json->length) {
    json->error = 1;
    return 0;
  }
  *raw = json->text + start;
  *raw_length = json->at - start;
  json->at++;
  return 1;
}

// Moves inside the object, or the array, that is the next value, for hammer_json_next_key or
// hammer_json_next_item. Sets `error` and returns 0 when the next value is not one.
static inline int hammer_json_enter_object(HammerJson *json) { return hammer_json_expect(json, '{'); }
static inline int hammer_json_enter_array(HammerJson *json) { return hammer_json_expect(json, '['); }

// Moves to the object's next key, reading it as hammer_json_string does, and past its colon, to its value;
// returns 0, past the closing brace, when there are no more.
static inline int hammer_json_next_key(HammerJson *json, const char **key, uint64_t *key_length) {
  char c = hammer_json_peek(json);
  if (c == '}') {
    json->at++;
    return 0;
  }
  if (c == ',') {
    json->at++;
    c = hammer_json_peek(json);
  }
  if (c != '"' || !hammer_json_string(json, key, key_length)) {
    json->error = 1;
    return 0;
  }
  return hammer_json_expect(json, ':');
}

// Moves to the array's next item; returns 0, past the closing bracket, when there are no more.
static inline int hammer_json_next_item(HammerJson *json) {
  char c = hammer_json_peek(json);
  if (c == ']') {
    json->at++;
    return 0;
  }
  if (c == ',') {
    json->at++;
    c = hammer_json_peek(json);
  }
  if (c == 0) {
    json->error = 1;
    return 0;
  }
  return 1;
}

// Whether a key, or a string's raw contents, is exactly `literal` (which must need no escaping).
static inline int hammer_json_key_is(const char *key, uint64_t key_length, const char *literal) {
  uint64_t i = 0;
  for (; i < key_length; i++) {
    if (literal[i] == 0 || literal[i] != key[i]) return 0;
  }
  return literal[i] == 0;
}

// Internal: moves to the next delimiter, past the rest of a number, true, false, or null.
static inline void hammer_json_rest(HammerJson *json) {
  while (json->at < json->length) {
    char c = json->text[json->at];
    if (c == ',' || c == ':' || c == '}' || c == ']' || c == ' ' || c == '\n' || c == '\r' || c == '\t') break;
    json->at++;
  }
}

// Moves past the next value, however deeply nested. Sets `error` when there is none, as before a stray
// delimiter.
static inline void hammer_json_skip(HammerJson *json) {
  char c = hammer_json_peek(json);
  const char *raw;
  uint64_t raw_length;
  if (c == '"') {
    hammer_json_string(json, &raw, &raw_length);
  } else if (c == '{') {
    json->at++;
    while (hammer_json_next_key(json, &raw, &raw_length)) hammer_json_skip(json);
  } else if (c == '[') {
    json->at++;
    while (hammer_json_next_item(json)) hammer_json_skip(json);
  } else if (c == 0) {
    json->error = 1;
  } else {
    uint64_t start = json->at;
    hammer_json_rest(json);
    if (json->at == start) json->error = 1;
  }
}

// Reads the next value, moving past it: 1 for true, 0 for anything else.
static inline int hammer_json_bool(HammerJson *json) {
  int value = hammer_json_peek(json) == 't';
  hammer_json_skip(json);
  return value;
}

// Reads a number as an integer, skipping any fraction or exponent, so 2.9 reads as 2. Unlike the other
// readers, it does not check `error`.
static inline int64_t hammer_json_int(HammerJson *json) {
  hammer_json_peek(json);
  uint64_t start = json->at;
  int negative = json->at < json->length && json->text[json->at] == '-';
  if (negative) json->at++;
  int64_t value = 0;
  while (json->at < json->length && json->text[json->at] >= '0' && json->text[json->at] <= '9') {
    value = value * 10 + (json->text[json->at++] - '0');
  }
  if (json->at == start) hammer_json_skip(json); // not a number
  else hammer_json_rest(json); // any fraction or exponent
  return negative ? -value : value;
}

// Reads a whole non-negative number, written without a fraction or exponent as a size or count is, into
// *value, and returns 1. For anything else, such as -1, 1.5, 1e3, or a string, or a number too large for a
// uint64_t, sets *value to 0 and returns 0, still moving past the value.
static inline int hammer_json_uint(HammerJson *json, uint64_t *value) {
  *value = 0;
  char c = hammer_json_peek(json);
  if (c < '0' || c > '9') {
    hammer_json_skip(json);
    return 0;
  }
  int fits = 1;
  while (json->at < json->length && json->text[json->at] >= '0' && json->text[json->at] <= '9') {
    uint64_t digit = (uint64_t)(json->text[json->at++] - '0');
    if (*value > (UINT64_MAX - digit) / 10) fits = 0;
    *value = *value * 10 + digit;
  }
  char next = json->at < json->length ? json->text[json->at] : 0;
  if (next == '.' || next == 'e' || next == 'E') {
    hammer_json_skip(json);
    fits = 0;
  }
  if (!fits) *value = 0;
  return fits;
}

// The number in four hex digits, as a \u escape has.
static inline uint32_t hammer_json_hex(const char *digits) {
  uint32_t value = 0;
  for (int i = 0; i < 4; i++) {
    char c = digits[i];
    value <<= 4;
    if (c >= '0' && c <= '9') value |= (uint32_t)(c - '0');
    else if (c >= 'a' && c <= 'f') value |= (uint32_t)(c - 'a' + 10);
    else if (c >= 'A' && c <= 'F') value |= (uint32_t)(c - 'A' + 10);
  }
  return value;
}

// Decodes a string's raw contents into `out` as UTF-8, returning its length. Never longer than the
// raw contents, so `out` needs at most raw_length bytes. A surrogate pair becomes one character. Adds no NUL.
//
//   char *name = hammer_must_alloc(raw_length + 1);
//   name[hammer_json_unescape(raw, raw_length, name)] = 0;
static inline uint64_t hammer_json_unescape(const char *raw, uint64_t raw_length, char *out) {
  uint64_t length = 0;
  for (uint64_t i = 0; i < raw_length; i++) {
    char c = raw[i];
    if (c != '\\' || i + 1 >= raw_length) {
      out[length++] = c;
      continue;
    }
    char escaped = raw[++i];
    switch (escaped) {
      case 'n': out[length++] = '\n'; break;
      case 't': out[length++] = '\t'; break;
      case 'r': out[length++] = '\r'; break;
      case 'b': out[length++] = '\b'; break;
      case 'f': out[length++] = '\f'; break;
      case 'u': {
        if (i + 4 >= raw_length) return length;
        uint32_t code = hammer_json_hex(raw + i + 1);
        i += 4;
        // A high surrogate followed by \uDC00-\uDFFF is one character outside the basic plane.
        if (code >= 0xD800 && code <= 0xDBFF && i + 6 < raw_length && raw[i + 1] == '\\' && raw[i + 2] == 'u') {
          uint32_t low = hammer_json_hex(raw + i + 3);
          if (low >= 0xDC00 && low <= 0xDFFF) {
            code = 0x10000 + ((code - 0xD800) << 10) + (low - 0xDC00);
            i += 6;
          }
        }
        if (code < 0x80) {
          out[length++] = (char)code;
        } else if (code < 0x800) {
          out[length++] = (char)(0xC0 | (code >> 6));
          out[length++] = (char)(0x80 | (code & 0x3F));
        } else if (code < 0x10000) {
          out[length++] = (char)(0xE0 | (code >> 12));
          out[length++] = (char)(0x80 | ((code >> 6) & 0x3F));
          out[length++] = (char)(0x80 | (code & 0x3F));
        } else {
          out[length++] = (char)(0xF0 | (code >> 18));
          out[length++] = (char)(0x80 | ((code >> 12) & 0x3F));
          out[length++] = (char)(0x80 | ((code >> 6) & 0x3F));
          out[length++] = (char)(0x80 | (code & 0x3F));
        }
        break;
      }
      default: out[length++] = escaped; break; // \" \\ \/
    }
  }
  return length;
}

// Starts json on the JSON object `object` and leaves it at key's value, for the readers above; 0 when
// object is 0, as a request's string that was not sent is, is not an object, or has no such key.
//
//   HammerJson json;
//   int headings = hammer_json_find(settings.data, settings.length, "chapterHeadings", &json) &&
//                  hammer_json_bool(&json);
static inline int hammer_json_find(const char *object, uint64_t length, const char *key, HammerJson *json) {
  if (!object) return 0;
  hammer_json_init(json, object, length);
  const char *found;
  uint64_t found_length;
  if (!hammer_json_enter_object(json)) return 0;
  while (hammer_json_next_key(json, &found, &found_length)) {
    if (hammer_json_key_is(found, found_length, key)) return 1;
    hammer_json_skip(json);
  }
  return 0;
}

#endif // HAMMER_JSON_H
