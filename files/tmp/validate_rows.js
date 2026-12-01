'use strict';
/* Comprueba el asset regenerado: qué filas tiene cada objeto según su ranura. */
const fs=require('fs');
const lines=fs.readFileSync('assets/item_info.txt','utf8').split('\n');
const bySlot=new Map();      // slottype -> {filas:Set, n}
const bad=[];
let noSpells=0;
for(const line of lines){
  if(!line)continue;
  const f=line.split('|');
  if(f.length<13){bad.push('campos='+f.length+' '+line.slice(0,60));continue;}
  const id=f[0], slot=f[6], spells=f[12];
  const rows=new Set();
  if(spells){
    for(const tok of spells.split(',')){
      const at=tok.lastIndexOf('@');
      if(at>0) rows.add(tok.slice(at+1));
    }
  } else noSpells++;
  const key=slot||'(vacío)';
  if(!bySlot.has(key)) bySlot.set(key,{filas:new Set(),n:0});
  const e=bySlot.get(key); e.n++;
  for(const r of rows) e.filas.add(r);
  const weapon = slot==='mainhand' || slot==='offhand';
  if(!weapon && (rows.has('Q')||rows.has('W')||rows.has('E'))) bad.push(id+' slot='+slot+' '+spells);
  if(weapon && rows.has('A') && rows.has('Q')) bad.push('mezcla A+Q en '+id);
}
console.log('objetos por ranura y filas que usan:');
for(const [slot,e] of [...bySlot.entries()].sort((a,b)=>b[1].n-a[1].n)) console.log('  '+slot.padEnd(12)+' n='+String(e.n).padEnd(5)+' filas='+[...e.filas].sort().join(','));
console.log('sin hechizos: '+noSpells);
console.log('violaciones: '+bad.length); bad.slice(0,10).forEach(b=>console.log('  '+b));
if(bad.length>0)process.exit(1);
