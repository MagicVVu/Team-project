"""Run compiled JUnit 4 tests when AGP 9 omits built-in Kotlin class directories."""
from pathlib import Path
import json,subprocess,zipfile

ROOT=Path(__file__).resolve().parents[1]
BUILD=ROOT/'frontend/app/build'
CACHE=ROOT/'.cache/p3-android-tests'
CACHE.mkdir(parents=True,exist_ok=True)
paths=(ROOT/'.cache/v15-test-classpath.txt').read_text(encoding='utf-8').strip().split(';')
paths = [str(BUILD/'intermediates/built_in_kotlinc/debugUnitTest/compileDebugUnitTestKotlin/classes'),
          str(BUILD/'intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes'),
          str(BUILD/'intermediates/javac/debug/compileDebugJavaWithJavac/classes')] + paths
paths=list(dict.fromkeys(p for p in paths if Path(p).exists()))
manifest='Manifest-Version: 1.0\r\n'
line='Class-Path: '+' '.join(Path(p).resolve().as_uri()+('/' if Path(p).is_dir() else '') for p in paths)
manifest+='\r\n '.join(line[i:i+70] for i in range(0,len(line),70))+'\r\n\r\n'
jar=CACHE/'classpath.jar'
with zipfile.ZipFile(jar,'w') as archive:archive.writestr('META-INF/MANIFEST.MF',manifest)
classes=BUILD/'intermediates/built_in_kotlinc/debugUnitTest/compileDebugUnitTestKotlin/classes'
names=sorted(str(p.relative_to(classes)).replace('\\','.').replace('/','.')[:-6] for p in classes.rglob('*Test.class') if '$' not in p.name)
result=subprocess.run(['D:/Android/jdk21/bin/java.exe','-cp',str(jar),'org.junit.runner.JUnitCore',*names],capture_output=True)
report=ROOT/'docs/versions/V1.5-P3/validation';report.mkdir(parents=True,exist_ok=True)
(report/'android-unit-tests.txt').write_bytes(result.stdout+result.stderr)
(report/'android-unit-tests.json').write_text(json.dumps({'exit_code':result.returncode,'classes':len(names),
    'runner':'JUnitCore with manifest classpath; AGP 9 classpath workaround','device_tests_run':False},indent=2)+'\n')
print((result.stdout+result.stderr).decode(errors='replace')[-4500:])
raise SystemExit(result.returncode)
