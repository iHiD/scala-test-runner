import dotty.tools.dotc.Driver
import dotty.tools.dotc.core.Contexts.Context
import dotty.tools.dotc.interfaces.Diagnostic.ERROR
import dotty.tools.dotc.reporting.{ConsoleReporter, Diagnostic, MessageKind}
import dotty.tools.dotc.util.SourcePosition

import java.io.{FileDescriptor, FileOutputStream, PrintStream}
import java.nio.charset.StandardCharsets.UTF_8

/** Compiles a program for bin/run-program.sh, as `scalac` would, and also writes one `@error_raised` event for each
  * error to standard output.
  *
  * The compiler's usual messages still go to the error output. The script sends standard output to the calls pipe. Read
  * docs/programs/structured_errors.md for the event's fields.
  */
object ProgramCompile:

  def main(args: Array[String]): Unit =
    // The checkpoint was saved while the test runner pointed System.out elsewhere, so we write to the file descriptor.
    val events   = new PrintStream(new FileOutputStream(FileDescriptor.out), true, UTF_8)
    val reporter = new EventReporter(events)
    new Driver().process(args, reporter)
    System.err.flush()
    events.flush()
    sys.exit(if reporter.hasErrors then 1 else 0)

  final class EventReporter(events: PrintStream) extends ConsoleReporter:
    override def doReport(dia: Diagnostic)(using Context): Unit =
      super.doReport(dia)
      if dia.level == ERROR then events.println(event(dia, messageAndPos(dia)))

  /** For example: `@error_raised compile 2 E007 Found: ... file Main.scala start_column 20 ...`, separated by tabs. */
  def event(dia: Diagnostic, raw: String)(using Context): String =
    val kind = if dia.msg.kind == MessageKind.Syntax then "syntax" else "compile"
    val code = if dia.msg.errorId.errorNumber >= 0 then f"E${dia.msg.errorId.errorNumber}%03d" else ""
    val pos  = atEnd(dia.pos.nonInlined)
    val fields =
      if !pos.exists then Seq(kind, "", code, plain(dia.msg.message))
      else
        // dotc counts lines and columns from 0, and a span's end is the character after it.
        val place = Seq(kind, (pos.startLine + 1).toString, code, plain(dia.msg.message), "file", pos.source.file.name)
        val start = Seq("start_column", (pos.startColumn + 1).toString)
        val end =
          if pos.end > pos.start then Seq("end_line", (pos.endLine + 1).toString, "end_column", pos.endColumn.toString)
          else Nil
        place ++ start ++ end
    ("@error_raised" +: (fields ++ Seq("raw", plain(raw))).map(escape)).mkString("\t")

  /** An error at the end of a file that ends with a new line points past the last line, so we move it back one
    * character, to the end of the last line, as dotc's own message does.
    */
  private def atEnd(pos: SourcePosition): SourcePosition =
    if pos.exists && pos.span.isZeroExtent && pos.start == pos.source.length && pos.start > 0
      && pos.source(pos.start - 1) == '\n'
    then pos.withSpan(pos.span.shift(-1))
    else pos

  /** dotc colours some words, such as `eof` in "expression expected but eof found", even with `-color:never`. */
  private def plain(text: String): String = text.replaceAll("\u001b\\[[0-9;]*m", "")

  def escape(field: String): String =
    field.flatMap:
      case '\\' => "\\\\"
      case '\t' => "\\t"
      case '\r' => "\\r"
      case '\n' => "\\n"
      case c    => c.toString
