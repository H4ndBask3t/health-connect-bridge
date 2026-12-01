#!/usr/bin/env node
// Validate Health Connect Bridge payload files. Zero dependencies, Node 18+.
//   node tools/validate.mjs FILE [FILE ...]   |   node tools/validate.mjs --inbox 2026-11-30.json   |   ... -  (stdin)
//   node tools/validate.mjs --link FILE       (print a one-tap link for a valid file)
// Same rules as tools/validate.py: the JSON Schema in spec/schema/v1 + rules JSON Schema can't express.
// Also importable: import { validateText } from "./validate.mjs".
import { readFileSync } from "node:fs";
import { dirname, join, basename } from "node:path";
import { fileURLToPath } from "node:url";

const HERE = dirname(fileURLToPath(import.meta.url));
const SCHEMA_PATH = join(HERE, "..", "spec", "schema", "v1", "health-connect-bridge.schema.json");
const MAX_PER_TYPE = 6;
const KNOWN_DAY = new Set(["$schema", "spec", "date", "v", "source", "meals"]);
const KNOWN_MEAL = new Set(["type", "kcal", "protein_g", "carbs_g", "fat_g", "fiber_g", "sugar_g", "sodium_mg", "name", "time"]);
const KNOWN_BUNDLE = new Set(["$schema", "spec", "source", "days"]);

const isObj = (v) => v !== null && typeof v === "object" && !Array.isArray(v);
function typeOk(v, t) {
  switch (t) {
    case "null": return v === null;
    case "boolean": return typeof v === "boolean";
    case "object": return isObj(v);
    case "array": return Array.isArray(v);
    case "string": return typeof v === "string";
    case "number": return typeof v === "number" && Number.isFinite(v);
    case "integer": return typeof v === "number" && Number.isInteger(v);
    default: return false;
  }
}
function realDate(s) {
  const [y, m, d] = s.split("-").map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  return dt.getUTCFullYear() === y && dt.getUTCMonth() === m - 1 && dt.getUTCDate() === d;
}
const j = (v) => JSON.stringify(v)?.slice(0, 40);

class Validator {
  constructor(root) { this.root = root; }
  resolve(ref) {
    if (!ref.startsWith("#/")) throw new Error("only local $ref supported: " + ref);
    return ref.slice(2).split("/").reduce((n, p) => n[p], this.root);
  }
  check(s, v, path, errs) {
    if (s.$ref) this.check(this.resolve(s.$ref), v, path, errs);
    if (s.if) {
      const probe = [];
      this.check(s.if, v, path, probe);
      const branch = probe.length === 0 ? s.then : s.else;
      if (branch) this.check(branch, v, path, errs);
    }
    if (s.type) {
      const types = Array.isArray(s.type) ? s.type : [s.type];
      if (!types.some((t) => typeOk(v, t))) { errs.push(`${path}: must be ${types.join(" or ")}, got ${j(v)}`); return; }
    }
    if ("const" in s && v !== s.const) errs.push(`${path}: must be ${j(s.const)}, got ${j(v)}`);
    if (s.enum && !s.enum.includes(v)) errs.push(`${path}: must be one of ${s.enum.join(", ")}, got ${j(v)}`);
    if (typeof v === "string") {
      if (s.maxLength !== undefined && [...v].length > s.maxLength) errs.push(`${path}: longer than ${s.maxLength} characters`);
      if (s.pattern && !new RegExp(s.pattern).test(v)) errs.push(`${path}: ${j(v)} has the wrong format`);
      else if (s.format === "date" && !realDate(v)) errs.push(`${path}: ${j(v)} is not a real calendar date`);
    }
    if (typeOk(v, "number")) {
      if (s.minimum !== undefined && v < s.minimum) errs.push(`${path}: must be >= ${s.minimum}, got ${v}`);
      if (s.maximum !== undefined && v > s.maximum) errs.push(`${path}: must be <= ${s.maximum}, got ${v}`);
    }
    if (isObj(v)) {
      for (const k of s.required ?? []) if (!(k in v)) errs.push(`${path}: missing required '${k}'`);
      for (const [k, sub] of Object.entries(s.properties ?? {})) if (k in v) this.check(sub, v[k], `${path}.${k}`, errs);
    }
    if (Array.isArray(v)) {
      if (s.minItems !== undefined && v.length < s.minItems) errs.push(`${path}: needs at least ${s.minItems} item(s)`);
      if (s.maxItems !== undefined && v.length > s.maxItems) errs.push(`${path}: at most ${s.maxItems} items`);
      if (s.items) v.forEach((item, i) => this.check(s.items, item, `${path}[${i}]`, errs));
    }
  }
}

function semantic(doc, errs, warns) {
  const isBundle = "days" in doc;
  const days = isBundle ? doc.days : [doc];
  if (isBundle) {
    for (const k of Object.keys(doc)) if (!KNOWN_BUNDLE.has(k)) warns.push(`$.${k}: unknown property (ignored)`);
    const seen = new Map();
    days.forEach((d, i) => {
      if (seen.has(d.date)) errs.push(`$.days[${i}].date: ${d.date} already used by $.days[${seen.get(d.date)}]`);
      else seen.set(d.date, i);
    });
  }
  days.forEach((d, i) => {
    const base = isBundle ? `$.days[${i}]` : "$";
    for (const k of Object.keys(d)) if (!KNOWN_DAY.has(k)) warns.push(`${base}.${k}: unknown property (ignored)`);
    const counts = {};
    d.meals.forEach((m, k) => {
      counts[m.type] = (counts[m.type] ?? 0) + 1;
      if (counts[m.type] === MAX_PER_TYPE + 1) errs.push(`${base}.meals[${k}]: more than ${MAX_PER_TYPE} '${m.type}' entries in one day`);
      for (const key of Object.keys(m)) if (!KNOWN_MEAL.has(key)) warns.push(`${base}.meals[${k}].${key}: unknown property (ignored; typo?)`);
    });
    if (!("v" in d)) warns.push(`${base}: no 'v'; always include v = current Unix time (seconds) so corrections apply`);
  });
}

export function validateText(text, { name = null, inbox = false, schema = null } = {}) {
  schema ??= JSON.parse(readFileSync(SCHEMA_PATH, "utf8"));
  const errs = [], warns = [];
  let doc;
  try { doc = JSON.parse(text); } catch (e) { return { errors: [`not valid JSON: ${e.message}`], warnings: [] }; }
  new Validator(schema).check(schema, doc, "$", errs);
  if (errs.length) return { errors: errs, warnings: warns };
  semantic(doc, errs, warns);
  if (inbox) {
    if ("days" in doc) errs.push("$: inbox files must contain one day, not a bundle");
    else if (name) {
      const b = basename(name);
      if (!/^\d{4}-\d{2}-\d{2}\.json$/.test(b)) errs.push(`file name '${b}' must be YYYY-MM-DD.json`);
      else if (b.slice(0, 10) !== doc.date) errs.push(`file name '${b}' does not match date ${doc.date}`);
    }
  }
  return { errors: errs, warnings: warns };
}

export function linkFor(text, scheme = "hcbridge") {
  const compact = JSON.stringify(JSON.parse(text));
  return `${scheme}://import?d=` + Buffer.from(compact, "utf8").toString("base64url");
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const args = process.argv.slice(2);
  const inbox = args.includes("--inbox"), link = args.includes("--link");
  const files = args.filter((a) => a !== "--inbox" && a !== "--link");
  if (!files.length) { console.log("usage: node tools/validate.mjs [--inbox] [--link] FILE... | -"); process.exit(2); }
  let bad = 0;
  for (const f of files) {
    const text = f === "-" ? readFileSync(0, "utf8") : readFileSync(f, "utf8");
    const { errors, warnings } = validateText(text, { name: f === "-" ? null : f, inbox });
    const label = f === "-" ? "stdin" : f;
    if (errors.length) { bad++; console.log(`INVALID ${label}`); errors.forEach((e) => console.log(`  error: ${e}`)); }
    else { console.log(`OK      ${label}`); if (link) console.log("  " + linkFor(text)); }
    warnings.forEach((w) => console.log(`  warning: ${w}`));
  }
  process.exit(bad ? 1 : 0);
}
