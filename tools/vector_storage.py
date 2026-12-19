"""Measure representation error on the bundled reference sample, using only the standard library."""
import json, math, struct
from pathlib import Path
rows=json.loads((Path(__file__).resolve().parents[1]/'app/src/androidTest/assets/bekko-reference.json').read_text())
vectors=[row['vector'] for row in rows]
def cosine(a,b):
    return sum(x*y for x,y in zip(a,b))/(math.hypot(*a)*math.hypot(*b))
def encode(v,kind):
    if kind=='int8':
        scale=max(map(abs,v))/127
        return [round(x/scale)*scale for x in v]
    fmt='<384'+kind
    return struct.unpack(fmt,struct.pack(fmt,*v))
for kind in ('f','e','int8'):
    decoded=[encode(v,kind) for v in vectors]
    errors=[abs(cosine(a,b)-cosine(decoded[i],decoded[j])) for i,a in enumerate(vectors) for j,b in enumerate(vectors) if i<j]
    print(kind,'mean pairwise error',sum(errors)/len(errors),'max error',max(errors))
