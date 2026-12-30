"""python tools/book/preview.py [--jdk ...] [--mods ...] — compile the standalone proof in build/book."""
import argparse
import json
import re
from pathlib import Path
from subprocess import run

root = Path(__file__).resolve().parents[2]
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--jdk', type=Path)
parser.add_argument('--mods', type=Path, help='optional read-only icon source')
args = parser.parse_args()
jdk = args.jdk / 'bin' if args.jdk else Path()
out = root / 'build/book/proof'
out.mkdir(parents=True, exist_ok=True)
client = root / 'src/main/java/com/endsustain/client'
screen = client / 'screen'
stories = json.loads((root / 'src/main/resources/assets/endsustain/finale_path/story.json').read_text('utf8'))['nodes']
# The packet doesn't carry cooldowns: fail this proof if the display diverges from server constants.
server = (client.parent / 'progress/FinaleActiveSkills.java').read_text('utf8')
page = (screen / 'BookPage.java').read_text('utf8')
values = re.search(r'COOLDOWNS\s*=\s*\{([^}]+)', server)[1]
seconds = [int(t.strip().strip('L').replace('_', '')) // 1000 for t in values.split(',')]
labels = re.findall(r'"(\d+)(秒|分钟)"', re.search(r'COOLDOWNS\s*=\s*\{([^}]+)', page)[1])
assert len(seconds) == 6 and seconds == [int(n) * (60 if unit == '分钟' else 1) for n, unit in labels]
run([jdk / 'javac', '--release', '17', '-encoding', 'UTF-8', '-d', out,
     screen / 'BookArt.java', screen / 'BookPage.java', screen / 'FinaleBook.java', Path(__file__).with_name('Preview.java')], check=True)
run([jdk / 'java', '-Djava.awt.headless=true', '-cp', out, 'com.endsustain.client.screen.Preview', root,
     *([args.mods] if args.mods else [])], input='\0'.join(node['text'] for node in stories).encode('utf8'), check=True)
