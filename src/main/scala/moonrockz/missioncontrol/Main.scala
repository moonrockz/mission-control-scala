package moonrockz.missioncontrol

import caseapp.*
import caseapp.core.Error as CaseAppError
import caseapp.core.RemainingArgs
import caseapp.core.app.{Command, CommandsEntryPoint}
import caseapp.core.help.Help
import caseapp.core.parser.Parser
import java.nio.file.{InvalidPathException, Path}
import kyo.{<, Console, KyoCommand, Sync}

final case class SharedOptions(
    @HelpMessage("Emit machine-readable JSON output")
    json: Boolean = false
)

final case class SourceOptions(
    @ValueDescription("NAME=DIR")
    @HelpMessage("Add a local data dictionary folder, or use local=DIR to replace the default")
    dictionary: List[NamedPath] = Nil,
    @ValueDescription("NAME=DIR")
    @HelpMessage("Add a local knowledge base folder, or use local=DIR to replace the default")
    kb: List[NamedPath] = Nil,
    @Recurse
    shared: SharedOptions = SharedOptions()
)

final case class GapOptions(
    @ValueDescription("WORKSPACE")
    @HelpMessage("Preview the saved gap against a live workspace without writing history")
    workspace: Option[String] = None,
    @HelpMessage("Include the full saved comparison alongside the selected gap")
    compare: Boolean = false,
    @Recurse
    sources: SourceOptions = SourceOptions()
)

object Main extends CommandsEntryPoint:

  final case class Output(status: Int, text: String)

  override def progName: String = "mission-control"

  override def description: String =
    "Trace explicit dependencies and compare requirement scenarios offline."

  override def main(args: Array[String]): Unit =
    if args.isEmpty then
      System.err.println(help.help())
      sys.exit(2)
    else super.main(args)

  override def exit(code: Int): Nothing =
    sys.exit(if code == 1 then 2 else code)

  private def errorOutput(problem: Problem, code: Int, json: Boolean): Output =
    Output(code, if json then Render.errorJson(problem) else Render.errorText(problem))

  private def runHistory(
      json: Boolean,
      action: => Either[Problem, String] < Sync
  ): Output < Sync =
    try action.map(_.fold(errorOutput(_, 1, json), Output(0, _)))
    catch case e: InvalidPathException => errorOutput(Problem(e.getMessage), 2, json)

  private def resolveWorkspace(
      folder: String,
      sources: SourceOptions
  ): Either[Problem, WorkspaceSources] =
    try WorkspaceSources.fromSelections(Path.of(folder), sources.dictionary, sources.kb)
    catch case e: InvalidPathException => Left(Problem(e.getMessage))

  sealed abstract class MissionCommand[T](using parser: Parser[T], baseHelp: Help[T])
      extends KyoCommand[T]:
    def argsSummary: String
    def executeParsed(options: T, remaining: RemainingArgs): Output < Sync

    override def help: Help[T] =
      super.help.copy(argsNameOption = Some(argsSummary))

    override lazy val finalHelp: Help[?] =
      help.withHelp

    override def error(message: CaseAppError): Nothing =
      System.err.println(message.message)
      this.exit(2)

    def executeArgs(args: List[String]): Output < Sync =
      if args.contains("--help") || args.contains("-h") then Output(0, help.help)
      else
        val wantsJson = args.contains("--json")
        parser.detailedParse(args) match
          case Left(err) =>
            errorOutput(Problem(err.message), 2, wantsJson)
          case Right((options, remaining)) =>
            executeParsed(options, remaining)

    run { (options, remaining) =>
      executeParsed(options, remaining).map { result =>
        if result.status == 0 then Console.printLine(result.text)
        else
          Console.printLineErr(result.text).andThen {
            Sync.defer(this.exit(result.status))
          }
      }
    }

  object Impact extends MissionCommand[SourceOptions]:
    override def name: String = "impact"
    def argsSummary: String = "WORKSPACE CONCEPT"

    def executeParsed(options: SourceOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.shared.json
      remaining.all.toList match
        case List(folder, concept) =>
          resolveWorkspace(folder, options) match
            case Left(problem) => errorOutput(problem, 2, json)
            case Right(ws)     =>
              WorkspaceReader.read(ws).map {
                case Left(problem)    => errorOutput(problem, 1, json)
                case Right(workspace) =>
                  workspace.compare(Vector(concept)) match
                    case Left(problem)     => errorOutput(problem, 2, json)
                    case Right(comparison) =>
                      Output(0, if json then Render.json(comparison) else Render.text(comparison))
              }
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  object Compare extends MissionCommand[SourceOptions]:
    override def name: String = "compare"
    def argsSummary: String = "WORKSPACE FIRST SECOND"

    def executeParsed(options: SourceOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.shared.json
      remaining.all.toList match
        case List(folder, first, second) =>
          resolveWorkspace(folder, options) match
            case Left(problem) => errorOutput(problem, 2, json)
            case Right(ws)     =>
              WorkspaceReader.read(ws).map {
                case Left(problem)    => errorOutput(problem, 1, json)
                case Right(workspace) =>
                  workspace.compare(Vector(first, second)) match
                    case Left(problem)     => errorOutput(problem, 2, json)
                    case Right(comparison) =>
                      Output(0, if json then Render.json(comparison) else Render.text(comparison))
              }
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  object Plan extends MissionCommand[SourceOptions]:
    override def name: String = "plan"
    def argsSummary: String = "WORKSPACE FIRST.yaml SECOND.yaml"

    def executeParsed(options: SourceOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.shared.json
      remaining.all.toList match
        case List(folder, first, second) =>
          resolveWorkspace(folder, options) match
            case Left(problem) => errorOutput(problem, 2, json)
            case Right(ws)     =>
              try
                ScenarioReader
                  .compare(Path.of(first), Path.of(second))(WorkspaceReader.read(ws))
                  .map {
                    case Left(problem) => errorOutput(problem, 1, json)
                    case Right(plan)   =>
                      Output(0, if json then PlanRender.json(plan) else PlanRender.text(plan))
                  }
              catch case e: InvalidPathException => errorOutput(Problem(e.getMessage), 2, json)
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  object Save extends MissionCommand[SourceOptions]:
    override def name: String = "save"
    def argsSummary: String = "WORKSPACE FIRST.yaml SECOND.yaml STORE"

    def executeParsed(options: SourceOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.shared.json
      remaining.all.toList match
        case List(folder, first, second, directory) =>
          resolveWorkspace(folder, options) match
            case Left(problem) => errorOutput(problem, 2, json)
            case Right(ws)     =>
              runHistory(
                json, {
                  val store = Path.of(directory)
                  ScenarioReader
                    .compare(Path.of(first), Path.of(second))(WorkspaceReader.read(ws))
                    .map {
                      case Left(problem) => Left(problem)
                      case Right(plan) => ForecastHistory.save(ws, store, Vector.empty, plan, json)
                    }
                }
              )
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  object Reopen extends MissionCommand[SharedOptions]:
    override def name: String = "reopen"
    def argsSummary: String = "STORE [VERSION]"

    def executeParsed(options: SharedOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.json
      remaining.all.toList match
        case directory :: version if version.size <= 1 =>
          runHistory(json, ForecastHistory.show(Path.of(directory), true, version.headOption, json))
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  object Gap extends MissionCommand[GapOptions]:
    override def name: String = "gap"
    def argsSummary: String = "STORE VERSION CHECK_IRI"

    def executeParsed(options: GapOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.sources.shared.json
      val hasSources = options.sources.dictionary.nonEmpty || options.sources.kb.nonEmpty
      if hasSources && options.workspace.isEmpty then
        errorOutput(Problem("Source folders require a workspace"), 2, json)
      else
        remaining.all.toList match
          case List(directory, version, check) =>
            options.workspace match
              case None =>
                runHistory(
                  json,
                  GapView.inspect(
                    Path.of(directory),
                    version,
                    Id(check),
                    None,
                    options.compare,
                    json
                  )
                )
              case Some(root) =>
                resolveWorkspace(root, options.sources) match
                  case Left(problem) => errorOutput(problem, 2, json)
                  case Right(ws)     =>
                    runHistory(
                      json,
                      GapView.inspect(
                        Path.of(directory),
                        version,
                        Id(check),
                        Some(ws),
                        options.compare,
                        json
                      )
                    )
          case _ =>
            errorOutput(Problem(help.usage), 2, json)

  object History extends MissionCommand[SharedOptions]:
    override def name: String = "history"
    def argsSummary: String = "STORE"

    def executeParsed(options: SharedOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.json
      remaining.all.toList match
        case List(directory) =>
          runHistory(json, ForecastHistory.show(Path.of(directory), false, None, json))
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  object Reassess extends MissionCommand[SourceOptions]:
    override def name: String = "reassess"
    def argsSummary: String = "WORKSPACE STORE"

    def executeParsed(options: SourceOptions, remaining: RemainingArgs): Output < Sync =
      val json = options.shared.json
      remaining.all.toList match
        case List(folder, directory) =>
          resolveWorkspace(folder, options) match
            case Left(problem) => errorOutput(problem, 2, json)
            case Right(ws)     =>
              runHistory(json, ForecastHistory.reassess(ws, Path.of(directory), json))
        case _ =>
          errorOutput(Problem(help.usage), 2, json)

  private val missionCommands: Seq[MissionCommand[?]] =
    Seq(Impact, Compare, Plan, Save, Reopen, Gap, History, Reassess)

  def commands: Seq[Command[?]] = missionCommands

  def execute(args: List[String]): Output < Sync =
    args match
      case Nil =>
        Output(2, help.help())
      case List("--help") | List("-h") | List("--usage") | List("help") =>
        Output(0, help.help())
      case List("help", cmdName) =>
        missionCommands.find(_.names.contains(List(cmdName))) match
          case Some(cmd) => Output(0, cmd.help.help)
          case None      => errorOutput(Problem(s"Unknown command: $cmdName"), 2, json = false)
      case cmdName :: rest =>
        missionCommands.find(_.names.contains(List(cmdName))) match
          case Some(cmd) => cmd.executeArgs(rest)
          case None      =>
            errorOutput(
              Problem(s"Unknown command: $cmdName\n${help.help()}"),
              2,
              json = args.contains("--json")
            )
