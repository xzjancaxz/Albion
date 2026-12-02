
import collections, sys
CATS=["Armas","Armadura de Pecho","Armadura de Cabeza","Armadura de Pies",
      "Armas Secundarias","Capas","Bolsas","Montura","Consumible",
      "Equipo de Recolección","Fabricación","Artefacto","Agricultura",
      "Mueble","Cosmética","Otros"]
def load(path, n=None):
    rows=[]
    with open(path,encoding='utf-8') as f:
        for i,line in enumerate(f,1):
            line=line.rstrip('\n')
            rows.append((i,line))
    return rows
it=load('assets/items.txt'); es=load('assets/names_es.txt')
print("items.txt lineas:",len(it))
print("names_es.txt lineas:",len(es))
errs=[]
ids=set(); ids_es=[]
cats=collections.Counter(); subs=collections.Counter()
for i,line in it:
    p=line.split('|')
    if len(p)!=7: errs.append((i,'campos',len(p),line)); continue
    iid,name,cat,sub,tier,ench,bm=p
    if not iid: errs.append((i,'id vacio'))
    if not name.strip(): errs.append((i,'nombre vacio',iid))
    if not cat.strip(): errs.append((i,'categoria vacia',iid))
    if not sub.strip(): errs.append((i,'subcategoria vacia',iid))
    if cat not in CATS: errs.append((i,'categoria desconocida',cat))
    try:
        t=int(tier); e=int(ench); b=int(bm)
    except ValueError:
        errs.append((i,'tier/enchant/bm no entero',line)); continue
    if not (0<=t<=8): errs.append((i,'tier fuera de rango',tier))
    if not (0<=e<=4): errs.append((i,'enchant fuera de rango',ench))
    if b not in (0,1): errs.append((i,'black_market no 0/1',bm))
    if iid in ids: errs.append((i,'id duplicado',iid))
    ids.add(iid); cats[cat]+=1; subs[(cat,sub)]+=1
for i,line in es:
    p=line.split('|')
    if len(p)!=2: errs.append(('es',i,'campos',len(p))); continue
    if not p[0] or not p[1].strip(): errs.append(('es',i,'vacio',line))
    ids_es.append(p[0])
if len(ids_es)!=len(set(ids_es)):
    errs.append(('es','ids duplicados',[x for x,c in collections.Counter(ids_es).items() if c>1][:10]))
print("ids distintos:",len(ids))
print("categorias presentes:",len(cats),"de",len(CATS))
faltan=[c for c in CATS if c not in cats]
print("categorias que faltan:",faltan)
print("subcategorias distintas:",len(subs))
for c in CATS:
    print("   %-24s %5d" % (c, cats.get(c,0)))
need=['T4_WOOD','T4_ORE','T4_FIBER','T4_HIDE','T4_ROCK']
print("recursos presentes:", [(x, x in ids) for x in need])
sin_linea = ids - set(ids_es)
sobran = set(ids_es) - ids
print("names_es sin linea para algun id:", len(sin_linea), "| ids extra en names_es:", len(sobran))
print("errores:", len(errs))
for e in errs[:10]: print("   ",e)
ok = (not errs) and not faltan and all(x in ids for x in need) \
     and len(ids)==len(it)==len(es) and not sin_linea and not sobran
print("RESULTADO:", "OK" if ok else "FALLO")
sys.exit(0 if ok else 1)
