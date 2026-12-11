import { describe, expect, it } from 'vitest';
import { SseParser } from './sseParser';

describe('SseParser', () => {
  it('parses multiple events in one chunk and preserves spaces, tabs, and empty lines', () => {
    const parser = new SseParser();
    const events = parser.feed(
      'event: start\ndata: Journalstream gestart\n\n' +
        'event: line\ndata:   twee spaties en\teentab\n\n' +
        'event: line\ndata:\n\n' +
        'event: exit\ndata: 0\n\n',
    );

    expect(events).toEqual([
      { event: 'start', data: 'Journalstream gestart' },
      { event: 'line', data: '  twee spaties en\teentab' },
      { event: 'line', data: '' },
      { event: 'exit', data: '0' },
    ]);
  });

  it('handles events split across arbitrary chunks and CRLF/CR line endings', () => {
    const parser = new SseParser();

    expect(parser.feed('event: li')).toEqual([]);
    expect(parser.feed('ne\r')).toEqual([]);
    expect(parser.feed('\ndata: regel 1\r\ndata: regel 2\r')).toEqual([]);
    expect(parser.feed('\n\r')).toEqual([
      { event: 'line', data: 'regel 1\nregel 2' },
    ]);
    expect(parser.feed('\nevent: line\rdata: via-cr\r\r')).toEqual([
      { event: 'line', data: 'via-cr' },
    ]);
  });

  it('ignores comments, unknown fields, and incomplete trailing events', () => {
    const parser = new SseParser();
    const events = parser.feed(
      ':heartbeat\n' +
        'id: 42\n' +
        'retry: 1000\n' +
        'unknown: ignored\n' +
        'event: line\n' +
        'data:geldig\n\n' +
        'event: line\n' +
        'data: onvolledig',
    );

    expect(events).toEqual([{ event: 'line', data: 'geldig' }]);
  });

  it('strips only a single optional space after colon', () => {
    const parser = new SseParser();
    const events = parser.feed(
      'event: line\ndata:\tmet-tab\n\n' +
        'event: line\ndata:geen-spatie\n\n' +
        'event: line\ndata:  een-spatie-over\n\n',
    );

    expect(events).toEqual([
      { event: 'line', data: '\tmet-tab' },
      { event: 'line', data: 'geen-spatie' },
      { event: 'line', data: ' een-spatie-over' },
    ]);
  });
});
