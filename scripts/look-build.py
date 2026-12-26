"""Keep ASM private to the appearance extension, isolated from mod loaders."""
from pathlib import Path
import zipfile, sys
build = Path(sys.argv[1])
with zipfile.ZipFile(build/'classes/look.jar','w',zipfile.ZIP_DEFLATED) as out:
    out.writestr('META-INF/MANIFEST.MF','Manifest-Version: 1.0\r\nPremain-Class: mclg.appearance.LookAgent\r\n\r\n')
    for f in ['vanilla.txt','LICENSE-ASM.txt']:out.write('vendor/look/'+f,f)
    def add(name,data):
        # Equal-length internal names preserve the class constant pool encoding.
        out.writestr(name.replace('org/objectweb/asm','mclg/internal/asm'),data.replace(b'org/objectweb/asm',b'mclg/internal/asm'))
    with zipfile.ZipFile('vendor/look/asm.jar') as jar:
        for name in jar.namelist():
            if name.startswith('org/objectweb/asm/') and name.endswith('.class'):add(name,jar.read(name))
    for name in ('LookAgent','LookAgent$1','LookAgent$1$1','LookAgent$1$2','Textures'):
        entry='mclg/appearance/'+name+'.class'
        add(entry,(build/'look-build'/entry).read_bytes())
