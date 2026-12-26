import java.io.{BufferedReader, FileReader, FileWriter}

object Interop:
  private val calls   = FileWriter(sys.env("INTEROP_CALLS"))
  private val replies = BufferedReader(FileReader(sys.env("INTEROP_REPLIES")))

  send("program_started", 0)

  def exec(name: String, args: Any*): String =
    // Two frames up is the student's code: it called the generated function, which called this.
    send(name, Throwable().getStackTrace()(2).getLineNumber, args*)

  private def send(name: String, line: Int, args: Any*): String = synchronized {
    calls.write((Seq(name, line) ++ args).mkString("\t") + "\n")
    calls.flush()

    val reply = Option(replies.readLine()).getOrElse("").split("\t", 2)
    if reply(0) != "ok" then
      System.out.flush()
      sys.exit(if reply(0) == "done" then 0 else 1)
    if reply.length > 1 then reply(1) else ""
  }
