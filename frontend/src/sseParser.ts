export interface SseEvent {
  event: string;
  data: string;
}

/**
 * Incrementele Server-Sent Events (SSE) parser.
 * Verwerkt CRLF, LF en CR (ook gesplitst over chunks), commentaren,
 * meervoudige data-velden en negeert onvolledige events aan het einde.
 */
export class SseParser {
  private buffer = '';
  private pendingCr = false;
  private eventName = '';
  private dataLines: string[] = [];
  private hasData = false;

  feed(chunk: string): SseEvent[] {
    if (!chunk) return [];

    let text = chunk;
    if (this.pendingCr) {
      this.pendingCr = false;
      if (text.startsWith('\n')) {
        text = text.slice(1);
      }
    }

    if (text.endsWith('\r')) {
      this.pendingCr = true;
    }

    this.buffer += text;
    const events: SseEvent[] = [];

    let lineStart = 0;
    for (let i = 0; i < this.buffer.length; i += 1) {
      const ch = this.buffer[i];
      if (ch === '\n') {
        const line = this.buffer.slice(lineStart, i);
        this.processLine(line, events);
        lineStart = i + 1;
      } else if (ch === '\r') {
        if (i + 1 < this.buffer.length) {
          const line = this.buffer.slice(lineStart, i);
          this.processLine(line, events);
          if (this.buffer[i + 1] === '\n') {
            i += 1;
          }
          lineStart = i + 1;
        } else {
          // Chunk eindigt op '\r': verwerk deze regel alvast en sla een eventuele '\n' aan het begin van de volgende chunk over.
          const line = this.buffer.slice(lineStart, i);
          this.processLine(line, events);
          lineStart = i + 1;
        }
      }
    }

    this.buffer = this.buffer.slice(lineStart);
    return events;
  }

  private processLine(line: string, events: SseEvent[]): void {
    if (line === '') {
      if (this.hasData) {
        events.push({
          event: this.eventName || 'message',
          data: this.dataLines.join('\n'),
        });
      }
      this.eventName = '';
      this.dataLines = [];
      this.hasData = false;
      return;
    }

    if (line.startsWith(':')) {
      return;
    }

    const colonIndex = line.indexOf(':');
    let field: string;
    let value: string;

    if (colonIndex === -1) {
      field = line;
      value = '';
    } else {
      field = line.slice(0, colonIndex);
      value = line.slice(colonIndex + 1);
      if (value.startsWith(' ')) {
        value = value.slice(1);
      }
    }

    if (field === 'event') {
      this.eventName = value;
    } else if (field === 'data') {
      this.dataLines.push(value);
      this.hasData = true;
    }
  }
}
