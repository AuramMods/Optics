"""Summarize each complete portal-loading.txt replay. All durations are milliseconds."""

import argparse
import csv
import json
import math
from pathlib import Path
from statistics import median


SCENES = ('cold-dense', 'return', 'evicted', 'fresh-empty', 'fresh-nether', 'concurrent')
WORK = ('arrivals', 'dirty', 'building', 'builds', 'bytes', 'indexBytes', 'steps', 'materials', 'tiles', 'links', 'storage', 'deferred')


def metrics(rows, target):
    walls = sorted(row['wallNs'] / 1e6 for row in rows)
    result = {f'p{rank}': round(walls[math.ceil(len(rows) * rank / 100) - 1], 3) for rank in (50, 95, 99)}
    result.update(frames=len(rows), worst=round(max(walls), 3), over33=sum(ms > 33 for ms in walls),
                  over50=sum(ms > 50 for ms in walls), twice=sum(ms > target * 2 for ms in walls),
                  excess=round(sum(max(0, ms - target) for ms in walls), 3))
    for key in ('builds', 'stale', 'links', 'materials', 'tiles', 'steps', 'bytes', 'indexBytes', 'arrivals', 'storage', 'reusedMeshes'):
        result[key] = sum(row.get(key, 0) for row in rows)
    for key in ('dirty', 'residentBytes', 'retainedBytes', 'bytes', 'indexBytes', 'materials', 'tiles', 'demand', 'visible', 'sections', 'arrivals'):
        result['peak_' + key] = max(row.get(key, 0) for row in rows)
    result['peak_upload'] = max(row['bytes'] + row['indexBytes'] + row['materials'] * 8192 for row in rows)
    result['max_ms'] = {key[:-2]: round(max(row[key] for row in rows) / 1e6, 3)
                        for key in rows[0] if key.endswith('Ns') and key != 'timeNs'}
    result['slow'] = [{key: value for key, value in row.items() if value} for row in rows if row['wallNs'] > 33000000]
    return result


def analyze(work, target):
    with (work / 'minecraft/portal-load.csv').open() as stream:
        frames = [{key: int(value) for key, value in row.items()} for row in csv.DictReader(stream)]
    starts = [index for index, row in enumerate(frames) if row['demand'] and (index == 0 or not frames[index - 1]['demand'])]
    if len(starts) != len(SCENES):
        raise ValueError(f'{work}: expected {len(SCENES)} openings, got {len(starts)} at {starts}')
    report = {}
    for name, start, following in zip(SCENES, starts, starts[1:] + [len(frames)]):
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
        lead = max(0, start - 8)
        result = metrics(frames[lead:stop], target)
        if 'retainedBytes' in rows[0] and following > stop:
            result['idle_peak_retained'] = max(row['retainedBytes'] for row in frames[stop:following])
            result['idle_end_retained'] = frames[following - 1]['retainedBytes']
        for key in ('center', 'views', 'visible'):
            index = first(key)
            result[key + '_ms'] = None if index is None else round((rows[index]['timeNs'] - demand) / 1e6, 3)
        result['settle_ms'] = round((rows[last]['timeNs'] - demand + rows[last]['wallNs']) / 1e6, 3) if len(rows) - last > 30 else None
        result['activation'] = metrics([row for row in frames[lead:stop] if row['timeNs'] < demand + 2e9], target)
        result['reveal'] = metrics(frames[max(lead, start + visible - 4):min(stop, start + visible + 9)], target)
        if name == 'concurrent':
            nested = next((index for index, row in enumerate(rows) if row['visible'] >= 3), None)
            if nested is not None:
                result['nested_ms'] = round((rows[nested]['timeNs'] - demand) / 1e6, 3)
                result['nested'] = metrics(frames[max(lead, start + nested - 4):min(stop, start + nested + 9)], target)
        result['loading'] = metrics(frames[lead:start + last + 1], target)
        if result['settle_ms'] is not None:
            result['settled'] = metrics(rows[max(last + 1, len(rows) - 120):], target)
        report[name] = result
    return report


def verify(work, report):
    with (work / 'console.log').open(errors='replace') as stream:
        snapshots = [line.split() for line in stream if line.startswith('QA_STATE ')]
    if not snapshots or any(not {'gl=0', 'visible=0', 'focused=0'}.issubset(state) for state in snapshots):
        raise ValueError(f'{work}: missing hidden, unfocused, GL-clean client snapshot: {snapshots}')
    for scene in SCENES:
        window = report[scene]
        for key, limit in (('links', 0), ('peak_upload', 256 * 1024), ('peak_tiles', 1),
                           ('peak_materials', 2), ('peak_retainedBytes', 32 << 20)):
            if window[key] > limit:
                raise ValueError(f'{work}: {scene} {key} reached {window[key]}, limit {limit}')
    if report['concurrent']['peak_demand'] < 2 or report['concurrent']['peak_visible'] < 3:
        raise ValueError(f'{work}: missing simultaneous roots or nested view')
    if not report['return'].get('idle_peak_retained') or report['return']['idle_end_retained']:
        raise ValueError(f'{work}: did not observe retention followed by eviction during the long turn away')


def summary(reports):
    def table(columns, windows):
        print('| Scene | Window | ' + ' | '.join(columns) + ' |')
        print('|---|---|' + '---:|' * len(columns))
        for scene in ('home', *SCENES):
            for window in windows:
                trials = [result[scene] if window == 'whole' else result[scene].get(window) for result in reports]
                if not all(trials):
                    continue
                cells = []
                for column in columns:
                    values = [trial.get(column) for trial in trials]
                    if None in values:
                        cells.append('n/a')
                    else:
                        value = max(values) if column.startswith('peak_') else median(values)
                        cells.append(f'{value:.2f}' if isinstance(value, float) else str(value))
                print(f'| {scene} | {window} | ' + ' | '.join(cells) + ' |')
        print()

    print(f'{len(reports)} trials. Medians of individual runs, maxima for peak columns. Times in ms.\n')
    table(('p50', 'p95', 'p99', 'worst', 'over33', 'over50', 'twice', 'excess'),
          ('whole', 'activation', 'reveal', 'nested', 'loading', 'settled'))
    table(('center_ms', 'views_ms', 'visible_ms', 'settle_ms', 'peak_dirty', 'peak_arrivals', 'peak_upload', 'peak_residentBytes',
           'peak_retainedBytes', 'builds', 'stale', 'links', 'tiles', 'materials', 'steps'), ('whole',))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('work', nargs='+', type=Path)
    parser.add_argument('--fps', type=float, default=60)
    parser.add_argument('--summary', action='store_true', help='Print Markdown tables for matched repeats of one build')
    parser.add_argument('--verify', action='store_true', help='Check pacing, demand and eviction in optimized replays')
    args = parser.parse_args()
    runs = [analyze(path, 1000 / args.fps) for path in args.work]
    if args.verify:
        for path, report in zip(args.work, runs):
            verify(path, report)
    if args.summary:
        summary(runs)
    else:
        print(json.dumps(dict(zip((path.name for path in args.work), runs)), indent=2))
