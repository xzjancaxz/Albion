'use strict';
/*
 * Regenera la COLUMNA DE HECHIZOS de assets/item_info.txt y crea
 * assets/shop_order.txt a partir de los volcados ao-bin-dumps.
 *
 * Por qué existe: el asset anterior anotaba cada hechizo como «id@N», donde N
 * era el campo @slots del craftingspelllist del volcado. Ese @slots significa
 * «ranura» (1,2,3 = Q,W,E en un arma; 1..N = ranura de PASIVA en una armadura),
 * pero el lector lo tomaba como «fila Q/W/E» siempre: de ahí que un peto
 * enseñara Q:3 · W:2. Aquí se traduce la ranura a la fila real del juego:
 *
 *   - arma (varias ranuras activas): @slots 1/2/3 -> Q/W/E
 *   - armadura (una sola ranura activa): ACTIVA (@A)
 *   - pasivas (grupo passivespell del volcado): PASIVA (@P)
 *
 * Uso:
 *   node gen_rows_and_order.js <dirDumps> <dirAssets> [--write]
 * Sin --write solo informa (dry-run).
 */
const fs = require('fs');
const path = require('path');

const DUMPS = process.argv[2] || '.';
const ASSETS = process.argv[3] || '.';
const WRITE = process.argv.includes('--write');

const asArray = (x) => (x == null ? [] : Array.isArray(x) ? x : [x]);
const attr = (o, k) => (o && o[k] != null ? String(o[k]) : '');
const readJson = (f) => JSON.parse(fs.readFileSync(path.join(DUMPS, f), 'utf8'));

/* ------------------------------------------------------------------ volcados */
const itemsRoot = readJson('items.json').items;
const spellsRoot = readJson('spells.json').spells;

const objects = new Map();      // uniquename -> objeto
const objectsList = [];
for (const [type, raw] of Object.entries(itemsRoot)) {
  if (type.startsWith('@') || type === 'shopcategories') continue;
  for (const obj of asArray(raw)) {
    const u = attr(obj, '@uniquename');
    if (!u) continue;
    if (!objects.has(u)) objects.set(u, obj);
    objectsList.push({ type, obj });
  }
}

// grupo de cada hechizo: el volcado los separa en activespell / passivespell
const spellGroup = new Map();
for (const [group, list] of Object.entries(spellsRoot)) {
  if (!Array.isArray(list)) continue;
  for (const s of list) {
    const u = attr(s, '@uniquename');
    if (u && !spellGroup.has(u)) spellGroup.set(u, group);
  }
}

/* --------------------------------------------------- resolución del árbol de
 * craftingspelllist: los objetos de tier alto solo llevan @reference al T4, que
 * es quien trae la lista real. Se aplica base -> derivado (craftspell suma,
 * removespell resta), igual que el cliente. */
function resolveSpells(obj) {
  const chain = [];
  const seen = new Set();
  let cur = obj;
  while (cur && cur.craftingspelllist) {
    const u = attr(cur, '@uniquename');
    if (seen.has(u)) break;
    seen.add(u);
    chain.push(cur.craftingspelllist);
    const ref = attr(cur.craftingspelllist, '@reference');
    cur = ref ? objects.get(ref) : null;
  }
  const out = [];
  for (let i = chain.length - 1; i >= 0; i--) {
    const csl = chain[i];
    for (const r of asArray(csl.removespell)) {
      const ru = attr(r, '@uniquename');
      const at = out.findIndex((e) => e.id === ru);
      if (ru && at >= 0) out.splice(at, 1);
    }
    for (const c of asArray(csl.craftspell)) {
      const id = attr(c, '@uniquename');
      if (!id) continue;
      const slot = parseInt(attr(c, '@slots'), 10) || 0;
      if (!out.some((e) => e.id === id)) out.push({ id, slot });
    }
  }
  return out;
}

/** Un hechizo es pasivo si el volcado lo agrupa como passivespell o si su
 *  nombre lo dice; el resto son habilidades activas de la ficha. */
function kindOf(id) {
  const group = spellGroup.get(id) || '';
  if (group === 'passivespell') return 'passive';
  if (group === 'activespell') return 'active';
  if (/^PASSIVE_/.test(id)) return 'passive';
  return 'active';       // sin ficha en spells.json: no se inventa una pasiva
}

/**
 * Fila real de la ficha según el tipo de objeto y la ranura del volcado.
 *
 * Un arma tiene sus ranuras activas en Q, W y E (en ese orden, sean 1, 2 o 3);
 * una armadura, una capa o un consumible tienen UNA ranura activa y por eso su
 * fila es ACTIVA, nunca Q/W/E. Las pasivas van todas a PASIVA.
 */
function rowCode(kind, slot, activeSlots, isWeapon) {
  if (kind === 'passive') return 'P';
  const qwe = isWeapon || activeSlots >= 2;
  if (qwe) {
    const n = slot >= 1 && slot <= 3 ? slot : 1;   // sin @slots: primera ranura
    return n === 1 ? 'Q' : n === 2 ? 'W' : 'E';
  }
  return 'A';            // una sola ranura activa (armaduras, capas, consumibles)
}

/* ---------------------------------------------- 1. reescritura de item_info */
const INFO = path.join(ASSETS, 'item_info.txt');
const original = fs.readFileSync(INFO, 'utf8');
const infoLines = original.split('\n');
const stats = { lines: 0, rewritten: 0, missing: 0, noSpells: 0, rows: {}, examples: {} };

for (let i = 0; i < infoLines.length; i++) {
  const line = infoLines[i];
  if (!line) continue;
  const bar = line.lastIndexOf('|');
  if (bar < 0) continue;
  const fields = line.slice(0, bar).split('|');
  const id = fields[0];
  stats.lines++;
  const obj = objects.get(id);
  if (!obj) { stats.missing++; continue; }

  const activeSlots = parseInt(attr(obj, '@activespellslots'), 10) || 0;
  // «weapons» es la categoría de tienda de las armas de verdad: las herramientas
  // de recolección y los estandartes de vanity comparten @slottype=mainhand pero
  // no tienen Q/W/E.
  const isWeapon = attr(obj, '@shopcategory') === 'weapons';
  const list = resolveSpells(obj);
  const cons = attr(obj, '@consumespell');     // pociones/comida: su habilidad
  if (cons && !list.some((e) => e.id === cons)) list.push({ id: cons, slot: 0 });

  const tokens = list.map((e) => {
    const kind = kindOf(e.id);
    const code = rowCode(kind, e.slot, activeSlots, isWeapon);
    stats.rows[code] = (stats.rows[code] || 0) + 1;
    return e.id + '@' + code;
  });
  if (tokens.length === 0) stats.noSpells++;
  if (WRITE) infoLines[i] = fields.join('|') + '|' + tokens.join(',');
  stats.rewritten++;
  if (stats.examples[id] == null && ['T8_ARMOR_PLATE_FEY', 'T8_2H_ARCANESTAFF',
    'T8_HEAD_PLATE_FEY', 'T8_SHOES_PLATE_FEY', 'T8_CAPE', 'T8_BAG'].includes(id)) {
    stats.examples[id] = tokens.join(',');
  }
}

/* ------------------------------------------- 2. orden del juego (shops) */
const shopRoot = itemsRoot.shopcategories;
const cats = asArray(shopRoot && shopRoot.shopcategory);
const catValue = new Map();           // shopcategory id -> @value
const sub1Value = new Map();          // shopsubcategory1 id -> @value
const sub2Value = new Map();          // shopsubcategory2 id -> @value
for (const c of cats) {
  catValue.set(attr(c, '@id'), parseInt(attr(c, '@value'), 10) || 0);
  for (const s of asArray(c.shopsubcategory)) {
    sub1Value.set(attr(s, '@id'), parseInt(attr(s, '@value'), 10) || 0);
    for (const s2 of asArray(s.shopsubcategory2)) {
      sub2Value.set(attr(s2, '@id'), parseInt(attr(s2, '@value'), 10) || 0);
    }
  }
}

/** lineId igual que Item.lineId(): sin T#, sin @encantamiento y sin _LEVEL. */
function lineIdOf(id) {
  let v = id;
  if (v.length > 3 && v[0] === 'T' && /\d/.test(v[1]) && v[2] === '_') v = v.slice(3);
  const at = v.indexOf('@');
  if (at >= 0) v = v.slice(0, at);
  const lvl = v.indexOf('_LEVEL');
  if (lvl >= 0) v = v.slice(0, lvl);
  return v;
}

// el catálogo trae categorías y subcategorías ya en español: se unen por id
const catalogSub = new Map();        // item id -> {cat, sub}
for (const line of fs.readFileSync(path.join(ASSETS, 'items.txt'), 'utf8').split('\n')) {
  if (!line) continue;
  const f = line.split('|');
  if (f.length < 7) continue;
  catalogSub.set(f[0], { cat: f[2], sub: f[3] });
}

// La clave lleva categoría+subcategoría porque el nombre en español se repite
// entre categorías («Varios» está en Otros, Fabricación…) y el orden del juego
// es por categoría: la misma palabra puede tener valores distintos.
const SEP = '\u001f';
const catRank = new Map();           // categoria es -> @value del shopcategory
const subRank = new Map();           // cat+sep+sub -> @value del shopsubcategory1
const lineRank = new Map();          // cat+sep+sub+sep+lineId -> @value del sub2
let mixedCount = 0;
for (const { obj } of objectsList) {
  const id = attr(obj, '@uniquename');
  const es = catalogSub.get(id);
  if (es == null) continue;
  const c0 = catValue.get(attr(obj, '@shopcategory')) || 0;
  const s1 = sub1Value.get(attr(obj, '@shopsubcategory1')) || 0;
  if (c0 > 0) {
    const prev = catRank.get(es.cat);
    if (prev == null) catRank.set(es.cat, c0);
    else if (prev !== c0) { mixedCount++; if (c0 < prev) catRank.set(es.cat, c0); }
  }
  const s2 = sub2Value.get(attr(obj, '@shopsubcategory2')) || 0;
  // Un nombre en español puede agrupar varios grupos crudos (p. ej. «Otros /
  // Varios» junta lootitem, labourers, maps…). Se queda el valor más bajo: es
  // donde el grupo empieza en el orden del juego, y así el resultado es estable.
  if (s1 > 0) {
    const key = es.cat + SEP + es.sub;
    const prev = subRank.get(key);
    if (prev == null) subRank.set(key, s1);
    else if (prev !== s1) { mixedCount++; if (s1 < prev) subRank.set(key, s1); }
  }
  if (s2 > 0) {
    const key = es.cat + SEP + es.sub + SEP + lineIdOf(id);
    const prev = lineRank.get(key);
    if (prev == null) lineRank.set(key, s2);
    else if (prev !== s2) { mixedCount++; if (s2 < prev) lineRank.set(key, s2); }
  }
}

const orderLines = [];
for (const [name, value] of [...catRank.entries()].sort((a, b) => a[1] - b[1] || (a[0] < b[0] ? -1 : 1))) {
  orderLines.push('C|' + name + '|' + value);
}
for (const [key, value] of [...subRank.entries()].sort((a, b) => a[1] - b[1] || (a[0] < b[0] ? -1 : 1))) {
  orderLines.push('S|' + key.replace(SEP, '|') + '|' + value);
}
for (const [key, value] of [...lineRank.entries()].sort((a, b) => a[1] - b[1] || (a[0] < b[0] ? -1 : 1))) {
  orderLines.push('L|' + key.split(SEP).join('|') + '|' + value);
}

/* --------------------------------------------------------------- 3. informe */
console.log('[item_info] líneas=' + stats.lines + ' reescritas=' + stats.rewritten +
  ' ausentes-en-volcado=' + stats.missing + ' sin-hechizos=' + stats.noSpells);
console.log('[item_info] filas emitidas: ' + JSON.stringify(stats.rows));
for (const [id, tokens] of Object.entries(stats.examples)) console.log('  ' + id + ' -> ' + tokens);
console.log('[shop_order] categorias=' + catRank.size + ' subcategorias=' + subRank.size + ' lineas=' + lineRank.size +
  ' claves-mezcladas=' + mixedCount);

if (WRITE) {
  // publicar con rename (atómico en este sandbox)
  const tmpInfo = INFO + '.nuevo';
  fs.writeFileSync(tmpInfo, infoLines.join('\n'), 'utf8');
  fs.renameSync(tmpInfo, INFO);
  const tmpOrder = path.join(ASSETS, 'shop_order.txt');
  fs.writeFileSync(tmpOrder + '.nuevo', orderLines.join('\n') + '\n', 'utf8');
  fs.renameSync(tmpOrder + '.nuevo', tmpOrder);
  console.log('[escrito] ' + INFO);
  console.log('[escrito] ' + tmpOrder + ' (' + orderLines.length + ' líneas)');
}
