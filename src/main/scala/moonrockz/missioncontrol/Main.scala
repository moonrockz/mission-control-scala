package moonrockz.missioncontrol

import java.nio.file.{InvalidPathException, Path}
import kyo.{<, AllowUnsafe, Sync}

object Main:
  private val usage = """mission-control impact WORKSPACE CONCEPT [--json]
                        |mission-control compare WORKSPACE FIRST SECOND [--json]
                        |mission-control plan WORKSPACE FIRST.yaml SECOND.yaml [--json]
                        |mission-control save WORKSPACE FIRST.yaml SECOND.yaml STORE [--json]
                        |mission-control reopen STORE [VERSION] [--json]
                        |mission-control gap STORE VERSION CHECK_IRI [--workspace WORKSPACE] [--compare] [--json]
                        |mission-control history STORE [--json]
                        |mission-control reassess WORKSPACE STORE [--json]
                        |For workspace commands, append [--dictionary NAME=DIR] [--kb NAME=DIR] before --json.
                        |Repeat for more folders. Use local to replace a default. Paths start at the working directory.
                        |Only save and reassess write history. Choose a new directory outside the workspace and its sources.""".stripMargin

  final case class Output(status: Int, text: String)

  def execute(args: List[String]): Output < Sync =
    val json = args.lastOption.contains("--json")
    val raw = if json then args.dropRight(1) else args
    def error(problem: Problem, code: Int) =
      Output(code, if json then Render.errorJson(problem) else Render.errorText(problem))
    def history(action: => Either[Problem, String] < Sync): Output < Sync =
      try action.map(_.fold(error(_, 1), Output(0, _)))
      catch case e: InvalidPathException => error(Problem(e.getMessage), 2)
    val (command, selected) =
      try WorkspaceSources.split(raw)
      catch case e: IllegalArgumentException => return error(Problem(e.getMessage), 2)
    def workspace(folder: String) = WorkspaceSources(Path.of(folder), selected)
    if selected.nonEmpty && (command.headOption.exists(Set("history", "reopen", "--help")) ||
        (command.headOption.contains("gap") && !command.drop(4).contains("--workspace")))
    then return error(Problem("Source folders require a workspace"), 2)
    command match
      case List("--help")                                    => Output(0, usage)
      case "gap" :: directory :: version :: check :: options =>
        val compare = options.lastOption.contains("--compare")
        val gapOptions = if compare then options.dropRight(1) else options
        gapOptions match
          case Nil =>
            history(GapView.inspect(Path.of(directory), version, Id(check), None, compare, json))
          case List("--workspace", root) =>
            history(
              GapView.inspect(
                Path.of(directory),
                version,
                Id(check),
                Some(workspace(root)),
                compare,
                json
              )
            )
          case _ => error(Problem(usage), 2)
      case List("history", directory) =>
        history(ForecastHistory.show(Path.of(directory), false, None, json))
      case "reopen" :: directory :: version if version.size <= 1 =>
        history(ForecastHistory.show(Path.of(directory), true, version.headOption, json))
      case List("reassess", folder, directory) =>
        history(ForecastHistory.reassess(workspace(folder), Path.of(directory), json))
      case List("save", folder, first, second, directory) =>
        history {
          val root = workspace(folder)
          val store = Path.of(directory)
          ScenarioReader.compare(Path.of(first), Path.of(second))(WorkspaceReader.read(root)).map {
            case Left(problem) => Left(problem)
            case Right(plan)   => ForecastHistory.save(root, store, Vector.empty, plan, json)
          }
        }
      case List("plan", folder, first, second) =>
        try
          val root = workspace(folder)
          ScenarioReader.compare(Path.of(first), Path.of(second))(WorkspaceReader.read(root)).map {
            case Left(problem) => error(problem, 1)
            case Right(plan)   =>
              Output(0, if json then PlanRender.json(plan) else PlanRender.text(plan))
          }
        catch case e: InvalidPathException => error(Problem(e.getMessage), 2)
      case name :: folder :: terms
          if (name == "impact" && terms.size == 1) || (name == "compare" && terms.size == 2) =>
        try
          WorkspaceReader.read(workspace(folder)).map {
            case Left(problem)    => error(problem, 1)
            case Right(workspace) =>
              workspace.compare(terms.toVector) match
                case Left(problem)     => error(problem, 2)
                case Right(comparison) =>
                  Output(0, if json then Render.json(comparison) else Render.text(comparison))
          }
        catch case e: InvalidPathException => error(Problem(e.getMessage), 2)
      case _ => error(Problem(usage), 2)

  def main(args: Array[String]): Unit =
    import AllowUnsafe.embrace.danger
    val result = Sync.Unsafe.evalOrThrow(execute(args.toList))
    if result.status == 0 then println(result.text)
    else
      System.err.println(result.text)
      sys.exit(result.status)
