import 'dart:async';
import 'dart:isolate';
import 'dart:math';

import 'package:flutter/material.dart';

void main() {
    runApp(const FortuneApp());
}

const fortunes = [
    'Сегодня твой код запустится с первого раза',
    'Точка с запятой уже знает, где ты ее потерял',
    'Следующий баг окажется опечаткой. Возможно',
    'Ошибка исчезнет в тот момент, когда ты позовешь преподавателя',
    'Нужный пример в документации окажется самым первым',
];

const simulationDraws = 100000000;
const printDelay = Duration(seconds: 1);
const jamMessage = 'Закончилась бумага';
final _random = Random();

Future<String> printFortune({required bool jammed}) {
    return Future.delayed(printDelay, () {
        if (jammed) {
            throw StateError(jamMessage);
        }
        return fortunes[_random.nextInt(fortunes.length)];
    });
}

List<int> countFortunes(int draws) {
    final random = Random(42);
    final counts = List<int>.filled(fortunes.length, 0);
    for (var draw = 0; draw < draws; draw++) {
        counts[random.nextInt(counts.length)]++;
    }
    return counts;
}

Future<List<int>> countInIsolate(int draws, void Function() onStarted) async {
    final replies = ReceivePort();
    try {
        await Isolate.spawn(
            _countAndExit,
            (replies.sendPort, draws),
            onExit: replies.sendPort,
        );
        onStarted();
        return (await replies.first) as List<int>;
    } finally {
        replies.close();
    }
}

void _countAndExit((SendPort, int) request) {
    final (reply, draws) = request;
    Isolate.exit(reply, countFortunes(draws));
}

class FortuneApp extends StatelessWidget {
    const FortuneApp({super.key});

    @override
    Widget build(BuildContext context) {
        return const MaterialApp(
            title: 'Автомат предсказаний',
            debugShowCheckedModeBanner: false,
            home: FortuneScreen(),
        );
    }
}

enum CheckMode {
    direct('Напрямую'),
    future('Внутри Future'),
    isolate('В изоляте');

    const CheckMode(this.label);

    final String label;
}

class FortuneScreen extends StatefulWidget {
    const FortuneScreen({super.key});

    @override
    State<FortuneScreen> createState() => _FortuneScreenState();
}

class _FortuneScreenState extends State<FortuneScreen> {
    final _ticks = ValueNotifier(0);
    final _journal = <String>[];
    late final Timer _ticker;
    var _jammed = false;
    var _useAwait = true;
    var _printing = false;
    var _checking = false;
    var _mode = CheckMode.direct;
    var _ticket = '';
    String? _checkStatus;
    List<int>? _counts;

    @override
    void initState() {
        super.initState();
        _ticker = Timer.periodic(const Duration(milliseconds: 200), (_) {
            _ticks.value++;
        });
    }

    @override
    void dispose() {
        _ticker.cancel();
        _ticks.dispose();
        super.dispose();
    }

    void _log(String message) {
        if (!mounted) {
            return;
        }
        setState(() {
            _journal.add(message);
            if (_journal.length > 18) {
                _journal.removeAt(0);
            }
        });
    }

    void _requestPrint() {
        if (_printing) {
            return;
        }
        final jammed = _jammed;
        final useAwait = _useAwait;
        setState(() {
            _printing = true;
            _ticket = 'Получаю предсказание';
        });
        if (useAwait) {
            unawaited(_printWithAwait(jammed));
        } else {
            unawaited(
                printFortune(jammed: jammed)
                        .then<void>(_acceptTicket)
                        .catchError(_rejectTicket)
                        .whenComplete(() => _finishPrint('whenComplete')),
            );
        }
        _log('Запущена печать');
    }

    Future<void> _printWithAwait(bool jammed) async {
        try {
            _acceptTicket(await printFortune(jammed: jammed));
        } catch (error) {
            _rejectTicket(error);
        } finally {
            _finishPrint('finally');
        }
    }

    void _acceptTicket(String fortune) {
        if (!mounted) {
            return;
        }
        setState(() => _ticket = fortune);
        _log('Предсказание получено');
    }

    void _rejectTicket(Object error) {
        if (!mounted) {
            return;
        }
        final message = error is StateError ? error.message : '$error';
        setState(() => _ticket = message);
        _log('Ошибка печати перехвачена');
    }

    void _finishPrint(String handler) {
        if (!mounted) {
            return;
        }
        setState(() => _printing = false);
        _log('$handler: автомат снова готов');
    }

    Future<void> _runCheck() async {
        if (_checking) {
            return;
        }
        final mode = _mode;
        setState(() {
            _checking = true;
            _counts = null;
            _checkStatus = null;
        });
        _log('Проверка:');
        await WidgetsBinding.instance.endOfFrame;
        if (!mounted) {
            return;
        }
        final startTick = _ticks.value;
        try {
            final counts = switch (mode) {
                CheckMode.direct => countFortunes(simulationDraws),
                CheckMode.future => await Future<List<int>>(
                    () => countFortunes(simulationDraws),
                ),
                CheckMode.isolate => await countInIsolate(
                    simulationDraws,
                    () => _log('Isolate.spawn: изолят запущен'),
                ),
            };
            if (!mounted) {
                return;
            }
            final ticks = _ticks.value - startTick;
            setState(() {
                _counts = counts;
                _checkStatus = 'Тиков во время проверки: $ticks';
            });
            _log(
                mode == CheckMode.isolate
                        ? 'ReceivePort: получено количество'
                        : 'Проверка завершена в основном изоляте',
            );
        } finally {
            if (mounted) {
                setState(() => _checking = false);
            }
        }
    }

    @override
    Widget build(BuildContext context) {
        return Scaffold(
            appBar: AppBar(title: const Text('Автомат предсказаний')),
            body: SafeArea(
                child: SingleChildScrollView(
                    padding: const EdgeInsets.all(16),
                    child: Center(
                        child: ConstrainedBox(
                            constraints: const BoxConstraints(maxWidth: 1080),
                            child: LayoutBuilder(
                                builder: (context, constraints) {
                                    final controls = Column(
                                        crossAxisAlignment: CrossAxisAlignment.stretch,
                                        spacing: 16,
                                        children: [
                                            _buildPrinter(context),
                                            _buildCheck(context),
                                        ],
                                    );
                                    final journal = _buildJournal(context);
                                    if (constraints.maxWidth >= 800) {
                                        return Row(
                                            crossAxisAlignment: CrossAxisAlignment.start,
                                            spacing: 16,
                                            children: [
                                                Expanded(child: controls),
                                                Expanded(child: journal),
                                            ],
                                        );
                                    }
                                    return Column(
                                        crossAxisAlignment: CrossAxisAlignment.stretch,
                                        spacing: 16,
                                        children: [controls, journal],
                                    );
                                },
                            ),
                        ),
                    ),
                ),
            ),
        );
    }

    Widget _buildPrinter(BuildContext context) {
        return _section(context, 'Предсказание', [
            _output(
                ConstrainedBox(
                    constraints: const BoxConstraints(minHeight: 20),
                    child: Text(_ticket),
                ),
            ),
            SegmentedButton<bool>(
                showSelectedIcon: false,
                segments: const [
                    ButtonSegment(value: true, label: Text('async/await')),
                    ButtonSegment(value: false, label: Text('Future API')),
                ],
                selected: {_useAwait},
                onSelectionChanged: _printing
                        ? null
                        : (selection) => setState(() => _useAwait = selection.single),
            ),
            MergeSemantics(
                child: Row(
                    children: [
                        const Expanded(child: Text('Имитировать сбой')),
                        Theme(
                            data: ThemeData.light(useMaterial3: false),
                            child: Switch(
                                value: _jammed,
                                activeThumbColor: Colors.blue,
                                activeTrackColor: Colors.blue.shade200,
                                inactiveThumbColor: Colors.grey,
                                inactiveTrackColor: Colors.grey.shade300,
                                overlayColor: const WidgetStatePropertyAll(Colors.transparent),
                                onChanged: _printing
                                        ? null
                                        : (value) => setState(() => _jammed = value),
                            ),
                        ),
                    ],
                ),
            ),
            FilledButton(
                onPressed: _printing ? null : _requestPrint,
                child: Text(_printing ? 'Получаю' : 'Получить предсказание'),
            ),
        ]);
    }

    Widget _buildCheck(BuildContext context) {
        final counts = _counts;
        final status = _checking ? 'Идет проверка' : _checkStatus;
        return _section(context, 'Проверка автомата', [
            ValueListenableBuilder<int>(
                valueListenable: _ticks,
                builder: (context, ticks, child) => Text('Таймер: $ticks'),
            ),
            DropdownButtonFormField<CheckMode>(
                isExpanded: true,
                initialValue: _mode,
                decoration: const InputDecoration(border: OutlineInputBorder()),
                onChanged: _checking
                        ? null
                        : (mode) {
                                if (mode != null) {
                                    setState(() => _mode = mode);
                                }
                            },
                items: [
                    for (final mode in CheckMode.values)
                        DropdownMenuItem(
                            value: mode,
                            child: Text(mode.label),
                        ),
                ],
            ),
            FilledButton(
                onPressed: _checking ? null : _runCheck,
                child: Text(_checking ? 'Проверяю' : 'Запустить проверку'),
            ),
            if (status != null)
                _output(
                    Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        spacing: 8,
                        children: [
                            Text(status),
                            if (counts != null)
                                Text(
                                    [
                                        for (var index = 0; index < counts.length; index++)
                                            '${fortunes[index]} (${counts[index]})',
                                    ].join('\n'),
                                ),
                        ],
                    ),
                ),
        ]);
    }

    Widget _buildJournal(BuildContext context) {
        const journalHeight = 180.0;
        return _section(context, 'Журнал событий', [
            _output(
                SizedBox(
                    height: journalHeight,
                    child: SingleChildScrollView(
                        reverse: true,
                        child: ConstrainedBox(
                            constraints: const BoxConstraints(minHeight: journalHeight),
                            child: Align(
                                alignment: Alignment.topLeft,
                                child: SelectableText(_journal.join('\n')),
                            ),
                        ),
                    ),
                ),
            ),
        ]);
    }

    Widget _section(BuildContext context, String title, List<Widget> children) {
        return Card.outlined(
            margin: EdgeInsets.zero,
            child: Padding(
                padding: const EdgeInsets.all(16),
                child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    spacing: 12,
                    children: [
                        Text(title, style: Theme.of(context).textTheme.titleMedium),
                        ...children,
                    ],
                ),
            ),
        );
    }

    Widget _output(Widget content) {
        return InputDecorator(
            decoration: const InputDecoration(border: OutlineInputBorder()),
            child: content,
        );
    }
}
