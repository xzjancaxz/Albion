# -*- coding: utf-8 -*-
"""Genera assets/items.txt y assets/names_es.txt.

Fuentes: _data/items.json (tipos de objeto) y _data/localization.json
(ya pre-digerido en _scratch_cat2/loc_names.json: clave -> {en, es}).
"""
import json, collections, os, sys, tempfile


def _unlink(path):
    try:
        os.unlink(path)
    except OSError:
        pass


def _write_tmp(path, lines):
    """Escribe `lines` en un .tmp junto al destino y devuelve su ruta (sin publicar)."""
    folder = os.path.dirname(os.path.abspath(path))
    os.makedirs(folder, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=folder, prefix='.' + os.path.basename(path) + '.',
                               suffix='.tmp')
    try:
        with os.fdopen(fd, 'w', encoding='utf-8', newline='\n') as f:
            for line in lines:
                f.write(line)
        os.chmod(tmp, 0o644)
    except BaseException:
        _unlink(tmp)
        raise
    return tmp


def _atomic_write(path, lines):
    """Publica con os.replace: el destino nunca queda a medio escribir."""
    tmp = _write_tmp(path, lines)
    try:
        os.replace(tmp, path)
    except BaseException:
        _unlink(tmp)
        raise

names = json.load(open('_scratch_cat2/loc_names.json', encoding='utf-8'))
raw = json.load(open('_data/items.json', encoding='utf-8'))['items']

kinds = {}
for k, v in raw.items():
    if k.startswith('@') or k == 'shopcategories':
        continue
    lst = v if isinstance(v, list) else ([v] if isinstance(v, dict) else [])
    for it in lst:
        u = it.get('@uniquename')
        if u:
            kinds[u] = (k, it)
print("definiciones:", len(kinds), file=sys.stderr)

CAT_BY_SHOP = {
    'weapons': 'Armas', 'armors': 'Armadura de Pecho', 'head': 'Armadura de Cabeza',
    'shoes': 'Armadura de Pies', 'offhands': 'Armas Secundarias', 'capes': 'Capas',
    'bags': 'Bolsas', 'mounts': 'Montura', 'consumables': 'Consumible',
    'gathering': 'Equipo de Recolección', 'crafting': 'Fabricación',
    'artefacts': 'Artefacto', 'farming': 'Agricultura', 'furniture': 'Mueble',
    'vanity': 'Cosmética', 'other': 'Otros',
}
SUB = {
    'weapons': {'bow': 'Arco', 'crossbow': 'Ballesta', 'axe': 'Hacha', 'dagger': 'Daga',
                'hammer': 'Martillo', 'knuckles': 'Guantes', 'mace': 'Maza',
                'quarterstaff': 'Bastón de guerra', 'spear': 'Lanza', 'sword': 'Espada',
                'arcanestaff': 'Bastón arcano', 'cursestaff': 'Bastón maldito',
                'firestaff': 'Bastón de fuego', 'froststaff': 'Bastón de escarcha',
                'holystaff': 'Bastón sagrado', 'naturestaff': 'Bastón de naturaleza',
                'shapeshifterstaff': 'Otro', 'other': 'Otro'},
    'armors': {'cloth_armor': 'Túnica de tela', 'leather_armor': 'Chaqueta de cuero',
               'plate_armor': 'Armadura de placas', 'other': 'Otro'},
    'head': {'cloth_helmet': 'Capucha de tela', 'leather_helmet': 'Capirote de cuero',
             'plate_helmet': 'Yelmo de placas', 'other': 'Otro'},
    'shoes': {'cloth_shoes': 'Sandalias', 'leather_shoes': 'Botas de cuero',
              'plate_shoes': 'Botas de placas', 'other': 'Otro'},
    'offhands': {'booktype': 'Libro', 'torchtype': 'Antorcha', 'shieldtype': 'Escudo',
                 'other': 'Otro'},
    'capes': {'other': 'Capa'},
    'bags': {'bags': 'Bolsa', 'satchels': 'Bolsa', 'other': 'Bolsa'},
    'mounts': {'basemounts': 'Montura', 'raremounts': 'Montura rara',
               'battle_mount': 'Montura de batalla', 'other': 'Montura'},
    'consumables': {'food': 'Comida', 'potions': 'Poción', 'tomes': 'Tomo',
                    'other': 'Otro', 'silverbag': 'Otro'},
    'gathering': {'fish': 'Pescado', 'fiber': 'Fibra', 'hide': 'Cuero', 'ore': 'Mineral',
                  'rock': 'Piedra', 'wood': 'Madera', 'tracking': 'Rastreo', 'other': 'Otro'},
    'crafting': {'resources': 'Recurso', 'refinedresources': 'Refinado', 'tokens': 'Ficha',
                 'cityresources': 'Recurso de ciudad', 'fish': 'Pescado',
                 'alchemy': 'Alquimia', 'other': 'Otro'},
    'artefacts': {},
    'farming': {'farm': 'Granja', 'herbgarden': 'Huerto', 'pasture': 'Pasto',
                'kennel': 'Perrera', 'farmingproducts': 'Producto de granja', 'other': 'Otro'},
    'furniture': {'repairkit': 'Kit de reparación', 'chest': 'Baúl', 'house': 'Casa',
                  'island': 'Isla', 'world': 'Mundo', 'other': 'Otro'},
    'vanity': {'avatar': 'Avatar', 'avatarring': 'Anillo de avatar', 'mounts': 'Montura',
               'weapons': 'Arma', 'armors': 'Armadura', 'head': 'Cabeza', 'shoes': 'Pies',
               'offhands': 'Secundaria', 'capes': 'Capa', 'killemotes': 'Emote de muerte',
               'other': 'Otro'},
    'other': {},
}
DEFAULT_SUB = {'Artefacto': 'Artefacto', 'Capas': 'Capa', 'Bolsas': 'Bolsa',
               'Otros': 'Varios', 'Montura': 'Montura', 'Consumible': 'Otro',
               'Cosmética': 'Otro', 'Fabricación': 'Recurso'}
BM_CATS = {'Armas', 'Armadura de Pecho', 'Armadura de Cabeza', 'Armadura de Pies',
           'Armas Secundarias', 'Capas', 'Bolsas'}

def classify(it):
    shop = it.get('@shopcategory')
    sub1 = it.get('@shopsubcategory1')
    cat = CAT_BY_SHOP.get(shop, 'Otros')
    table = SUB.get(shop)
    sub = None
    if table is not None and sub1 is not None:
        sub = table.get(sub1)
    if sub is None:
        sub = DEFAULT_SUB.get(cat, 'Varios')
    return cat, sub

def entries_for(kind, u, it):
    """[(id, clave_de_nombre, enchant, tier)] de una definición."""
    tier = it.get('@tier')
    tier = int(tier) if str(tier or '').isdigit() else 0
    if kind == 'journalitem' and (u + '_EMPTY') in names and (u + '_FULL') in names:
        return [(u, u, 0, tier), (u + '_EMPTY', u + '_EMPTY', 0, tier),
                (u + '_FULL', u + '_FULL', 0, tier)]
    if '@enchantmentlevel' in it:
        lvl = int(it['@enchantmentlevel'])
        if lvl == 0:
            return [(u, u, 0, tier)]
        return [(u + '@' + str(lvl), u, lvl, tier)]
    out = [(u, u, 0, tier)]
    en = it.get('enchantments')
    if isinstance(en, dict):
        lst = en.get('enchantment') or []
        if isinstance(lst, dict):
            lst = [lst]
        for e in lst:
            n = int(e['@enchantmentlevel'])
            if n > 0:
                key = u + '_LEVEL' + str(n)
                out.append((u + '@' + str(n), key if key in names else u, n, tier))
    return out

def clean(s):
    if s is None:
        return None
    return ' '.join(str(s).replace('|', '/').split()).strip()

rows = {}
dropped = collections.Counter()
es_fallback = []
skins = 0
for u, (kind, it) in kinds.items():
    cat, sub = classify(it)
    bm = 1 if cat in BM_CATS else 0
    for iid, nkey, lvl, tier in entries_for(kind, u, it):
        rec = names.get(nkey)
        en = clean(rec.get('en')) if rec else None
        if not en:
            dropped[kind] += 1
            continue
        es = clean(rec.get('es'))
        if not es:
            es = en
            es_fallback.append(iid)
        if iid in rows:
            raise SystemExit('id duplicado: ' + iid)
        rows[iid] = (en, es, cat, sub, tier, lvl, bm)

print("filas:", len(rows), "| skins omitidas:", skins, "| sin nombre:", sum(dropped.values()),
      "| ES desde EN:", len(es_fallback), file=sys.stderr)
print("sin nombre por tipo:", dict(dropped), file=sys.stderr)

ids = sorted(rows)
items_lines = ('%s|%s|%s|%s|%d|%d|%d\n' % (iid, rows[iid][0], rows[iid][2], rows[iid][3],
                                            rows[iid][4], rows[iid][5], rows[iid][6])
               for iid in ids)
names_lines = ('%s|%s\n' % (iid, rows[iid][1]) for iid in ids)

# El directorio del informe se comprueba/crea ANTES de publicar los assets: si no
# se puede crear, se aborta sin haber tocado los .txt existentes.
REPORT_DIR = '_scratch_cat2'
os.makedirs(REPORT_DIR, exist_ok=True)
if not os.path.isdir(REPORT_DIR):
    raise SystemExit('no existe el directorio del informe: ' + REPORT_DIR)

# Ambos assets se escriben a .tmp y solo se publican con os.replace cuando los dos
# están completos, así un fallo no deja items.txt/names_es.txt a medias.
items_tmp = names_tmp = None
try:
    items_tmp = _write_tmp('assets/items.txt', items_lines)
    names_tmp = _write_tmp('assets/names_es.txt', names_lines)
    os.replace(items_tmp, 'assets/items.txt')
    items_tmp = None
    os.replace(names_tmp, 'assets/names_es.txt')
    names_tmp = None
finally:
    for leftover in (items_tmp, names_tmp):
        if leftover:
            _unlink(leftover)

cats = collections.Counter(rows[i][2] for i in ids)
subs = collections.Counter((rows[i][2], rows[i][3]) for i in ids)
report = {'ids': ids, 'es_fallback': es_fallback,
          'cats': cats.most_common(),
          'subs': [list(map(str, k)) + [v] for k, v in subs.most_common()]}
_atomic_write(os.path.join(REPORT_DIR, 'report.json'),
              [json.dumps(report, ensure_ascii=False)])
print("categorias:", len(cats), file=sys.stderr)
for c, n in cats.most_common():
    print("   %-24s %d" % (c, n), file=sys.stderr)
