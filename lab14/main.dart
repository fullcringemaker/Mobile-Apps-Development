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
final fortuneRandom = Random();

Future<String> printFortune({required bool jammed}) {
    return Future.delayed(printDelay, () {
        if (jammed) {
            throw StateError(jamMessage);
        }
        return fortunes[fortuneRandom.nextInt(fortunes.length)];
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
            countAndExit,
            (replies.sendPort, draws),
            onExit: replies.sendPort,
        );
        onStarted();
        return (await replies.first) as List<int>;
    } finally {
        replies.close();
    }
}

void countAndExit((SendPort, int) request) {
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
    State<FortuneScreen> createState() => FortuneScreenState();
}

class FortuneScreenState extends State<FortuneScreen> {
    final ticks = ValueNotifier(0);
    final journal = <String>[];
    late final Timer ticker;
    var jammed = false;
    var useAwait = true;
    var printing = false;
    var checking = false;
    var selectedMode = CheckMode.direct;
    var ticket = '';
    String? checkStatus;
    List<int>? fortuneCounts;

    @override
    void initState() {
        super.initState();
        ticker = Timer.periodic(const Duration(milliseconds: 200), (_) {
            ticks.value++;
        });
    }

    @override
    void dispose() {
        ticker.cancel();
        ticks.dispose();
        super.dispose();
    }

    void addLog(String message) {
        if (!mounted) {
            return;
        }
        setState(() {
            journal.add(message);
            if (journal.length > 18) {
                journal.removeAt(0);
            }
        });
    }

    void requestPrint() {
        if (printing) {
            return;
        }
        setState(() {
            printing = true;
            ticket = 'Получаю предсказание';
        });
        if (useAwait) {
            printWithAwait(jammed);
        } else {
            printFortune(jammed: jammed)
                .then<void>(acceptTicket)
                .catchError(rejectTicket)
                .whenComplete(
                    () => finishPrint('whenComplete: автомат снова готов'),
                );
        }
        addLog('Запущена печать');
    }

    Future<void> printWithAwait(bool jammed) async {
        try {
            acceptTicket(await printFortune(jammed: jammed));
        } catch (error) {
            rejectTicket(error);
        }
        finishPrint('Автомат снова готов');
    }

    void acceptTicket(String fortune) {
        if (!mounted) {
            return;
        }
        setState(() => ticket = fortune);
        addLog('Предсказание получено');
    }

    void rejectTicket(Object error) {
        if (!mounted) {
            return;
        }
        final message = error is StateError ? error.message : '$error';
        setState(() => ticket = message);
        addLog('Ошибка печати перехвачена');
    }

    void finishPrint(String message) {
        if (!mounted) {
            return;
        }
        setState(() => printing = false);
        addLog(message);
    }

    Future<void> runCheck() async {
        if (checking) {
            return;
        }
        final mode = selectedMode;
        setState(() {
            checking = true;
            fortuneCounts = null;
            checkStatus = null;
        });
        addLog('Проверка:');
        await WidgetsBinding.instance.endOfFrame;
        if (!mounted) {
            return;
        }
        final startTick = ticks.value;
        try {
            final counts = switch (mode) {
                CheckMode.direct => countFortunes(simulationDraws),
                CheckMode.future => await Future<List<int>>(
                    () => countFortunes(simulationDraws),
                ),
                CheckMode.isolate => await countInIsolate(
                    simulationDraws,
                    () => addLog('Isolate.spawn: изолят запущен'),
                ),
            };
            if (!mounted) {
                return;
            }
            final ticksDuringCheck = ticks.value - startTick;
            setState(() {
                fortuneCounts = counts;
                checkStatus = 'Тиков во время проверки: $ticksDuringCheck';
            });
            addLog(
                mode == CheckMode.isolate
                        ? 'ReceivePort: получено количество'
                        : 'Проверка завершена в основном изоляте',
            );
        } finally {
            if (mounted) {
                setState(() => checking = false);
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
                                            buildPrinter(context),
                                            buildCheck(context),
                                        ],
                                    );
                                    final journal = buildJournal(context);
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

    Widget buildPrinter(BuildContext context) {
        return section(context, 'Предсказание', [
            output(
                ConstrainedBox(
                    constraints: const BoxConstraints(minHeight: 20),
                    child: Text(ticket),
                ),
            ),
            SegmentedButton<bool>(
                showSelectedIcon: false,
                segments: const [
                    ButtonSegment(value: true, label: Text('async/await')),
                    ButtonSegment(value: false, label: Text('Future API')),
                ],
                selected: {useAwait},
                onSelectionChanged: printing
                        ? null
                        : (selection) => setState(() => useAwait = selection.single),
            ),
            MergeSemantics(
                child: Row(
                    children: [
                        const Expanded(child: Text('Имитировать сбой')),
                        Theme(
                            data: ThemeData.light(useMaterial3: false),
                            child: Switch(
                                value: jammed,
                                activeThumbColor: Colors.blue,
                                activeTrackColor: Colors.blue.shade200,
                                inactiveThumbColor: Colors.grey,
                                inactiveTrackColor: Colors.grey.shade300,
                                overlayColor: const WidgetStatePropertyAll(Colors.transparent),
                                onChanged: printing
                                        ? null
                                        : (value) => setState(() => jammed = value),
                            ),
                        ),
                    ],
                ),
            ),
            FilledButton(
                onPressed: printing ? null : requestPrint,
                child: Text(printing ? 'Получаю' : 'Получить предсказание'),
            ),
        ]);
    }

    Widget buildCheck(BuildContext context) {
        final counts = fortuneCounts;
        final status = checking ? 'Идет проверка' : checkStatus;
        return section(context, 'Проверка автомата', [
            ValueListenableBuilder<int>(
                valueListenable: ticks,
                builder: (context, ticks, child) => Text('Таймер: $ticks'),
            ),
            DropdownButtonFormField<CheckMode>(
                isExpanded: true,
                initialValue: selectedMode,
                decoration: const InputDecoration(border: OutlineInputBorder()),
                onChanged: checking
                        ? null
                        : (mode) {
                                if (mode != null) {
                                    setState(() => selectedMode = mode);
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
                onPressed: checking ? null : runCheck,
                child: Text(checking ? 'Проверяю' : 'Запустить проверку'),
            ),
            if (status != null)
                output(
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

    Widget buildJournal(BuildContext context) {
        const journalHeight = 180.0;
        return section(context, 'Журнал событий', [
            output(
                SizedBox(
                    height: journalHeight,
                    child: SingleChildScrollView(
                        reverse: true,
                        child: ConstrainedBox(
                            constraints: const BoxConstraints(minHeight: journalHeight),
                            child: Align(
                                alignment: Alignment.topLeft,
                                child: SelectableText(journal.join('\n')),
                            ),
                        ),
                    ),
                ),
            ),
        ]);
    }

    Widget section(BuildContext context, String title, List<Widget> children) {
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

    Widget output(Widget content) {
        return InputDecorator(
            decoration: const InputDecoration(border: OutlineInputBorder()),
            child: content,
        );
    }
}
