"""Summarize each complete portal-loading.txt replay. All durations are milliseconds."""

import argparse
import csv
import json
import math
from pathlib import Path


SCENES = ('cold-dense', 'return', 'evicted', 'fresh-empty', 'fresh-nether', 'concurrent')
WORK = ('arrivals', 'dirty', 'building', 'builds', 'bytes', 'indexBytes', 'steps', 'materials', 'tiles', 'links', 'storage', 'deferred')


def metrics(rows, target):
    walls = sorted(row['wallNs'] / 1e6 for row in rows)
    result = {f'p{rank}': round(walls[math.ceil(len(rows) * rank / 100) - 1], 3) for rank in (50, 95, 99)}
    result.update(frames=len(rows), worst=round(max(walls), 3), over33=sum(ms > 33 for ms in walls),
                  over50=sum(ms > 50 for ms in walls), twice=sum(ms > target * 2 for ms in walls),
                  excess=round(sum(max(0, ms - target) for ms in walls), 3))
    for key in ('builds', 'stale', 'links', 'materials', 'tiles', 'steps', 'bytes', 'indexBytes', 'arrivals', 'storage'):
        result[key] = sum(row[key] for row in rows)
    for key in ('dirty', 'residentBytes', 'bytes', 'indexBytes', 'materials', 'tiles', 'demand', 'visible', 'sections'):
        result['peak_' + key] = max(row[key] for row in rows)
    result['peak_upload'] = max(row['bytes'] + row['indexBytes'] + row['materials'] * 8192 for row in rows)
    result['max_ms'] = {key[:-2]: round(max(row[key] for row in rows) / 1e6, 3)
                        for key in rows[0] if key.endswith('Ns') and key != 'timeNs'}
    result['slow'] = [{key: value for key, value in row.items() if value} for row in rows if row['wallNs'] > 33000000]
    return result


def analyze(work, target):
    with (work / 'minecraft/portal-load.csv').open() as stream:
        frames = [{key: int(value) for key, value in row.items()} for row in csv.DictReader(stream)]
    starts = [index for index, row in enumerate(frames) if row['demand'] and not frames[index - 1]['demand']]
    if len(starts) != len(SCENES):
        raise ValueError(f'{work}: expected {len(SCENES)} openings, got {len(starts)} at {starts}')
    report = {}
    for name, start in zip(SCENES, starts):
        stop = next((index for index in range(start, len(frames)) if not frames[index]['demand']), len(frames))
        demand = frames[start]['timeNs']
        rows = frames[start:stop]
        if name == SCENES[0]:
            report['home'] = metrics([row for row in frames[:start] if 500e6 < demand - row['timeNs'] <= 3500e6], target)
        def first(key):
            return next((index for index, row in enumerate(rows) if row[key]), None)

        visible = first('visible')
        if visible is None:
            raise ValueError(f'{work}: no confirmed samples for {name}')
        last = max([visible] + [index for index, row in enumerate(rows) if any(row[key] for key in WORK)])
        result = metrics(frames[start - 8:stop], target)
        for key in ('center', 'views', 'visible'):
            index = first(key)
            result[key + '_ms'] = None if index is None else round((rows[index]['timeNs'] - demand) / 1e6, 3)
        result['settle_ms'] = round((rows[last]['timeNs'] - demand + rows[last]['wallNs']) / 1e6, 3) if len(rows) - last > 30 else None
        result['activation'] = metrics([row for row in frames[start - 8:stop] if row['timeNs'] < demand + 2e9], target)
        result['loading'] = metrics(frames[start - 8:start + last + 1], target)
        if result['settle_ms'] is not None:
            result['settled'] = metrics(rows[max(last + 1, len(rows) - 120):], target)
        report[name] = result
    return report


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('work', nargs='+', type=Path)
    parser.add_argument('--fps', type=float, default=60)
    args = parser.parse_args()
    print(json.dumps({path.name: analyze(path, 1000 / args.fps) for path in args.work}, indent=2))
