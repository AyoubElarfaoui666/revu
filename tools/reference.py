"""Generate Android parity fixtures from the pinned host Q8_0 runtime only."""
import hashlib, json, pathlib, subprocess, sys
runtime, model = sys.argv[1:3]
assert hashlib.sha256(pathlib.Path(model).read_bytes()).hexdigest() == '0b0214214287e90ffb98ffb47e1071e5b193fb420d1d99b2ec8aab0ebb507fc0'
texts = ["Learn German for Beginners","تعلم اللغة الألمانية للمبتدئين","Deutsch lernen A1",
         "Apprendre l’allemand facilement","كيفاش نتعلم الألمانية؟","kifach nt3lem allemand",
         "C++ C# AI","Football match","Kotlin coroutines","Learn Spanish","Cooking rice"]
out = subprocess.run([runtime,model],input='\n'.join(texts)+'\n',text=True,stdout=subprocess.PIPE,check=True)
rows = []
for text, line in zip(texts,out.stdout.splitlines(),strict=True):
    vector = list(map(float,line.split()))
    assert len(vector)==384 and abs(sum(x*x for x in vector)-1)<1e-4
    rows.append(dict(text=text,vector=vector))
    print(text, round(sum(a*b for a,b in zip(rows[0]['vector'],vector)),5))
pathlib.Path('app/src/androidTest/assets/bekko-reference.json').write_text(json.dumps(rows,ensure_ascii=False))
