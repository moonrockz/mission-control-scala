package moonrockz.missioncontrol

import java.nio.file.{Files, LinkOption, Path}
import java.security.MessageDigest
import java.util.HexFormat
import kyo.{<, Sync}
import org.snakeyaml.engine.v2.api.{Load, LoadSettings}
import org.snakeyaml.engine.v2.schema.FailsafeSchema
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

private object ScenarioReader:
  private val settings = LoadSettings
    .builder()
    .setSchema(new FailsafeSchema())
    .setAllowDuplicateKeys(false)
    .setMaxAliasesForCollections(0)
    .build()

  private def attempt[A](read: => A): Either[Problem, A] =
    try Right(read)
    catch case NonFatal(e) => Left(Problem(Option(e.getMessage).getOrElse("Invalid scenario")))

  private def read(path: Path): Scenario =
    require(
      Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
      s"Expected a local scenario file: $path"
    )
    val bytes = Files.readAllBytes(path)
    val data: Map[String, Any] =
      new Load(settings).loadFromInputStream(new java.io.ByteArrayInputStream(bytes)) match
        case m: java.util.Map[?, ?] =>
          m.asScala.iterator.map {
            case (key: String, value) => key -> value
            case _ => throw IllegalArgumentException(s"$path: expected text keys")
          }.toMap
        case _ => throw IllegalArgumentException(s"$path: expected a scenario mapping")
    require(
      data.keySet == Set("id", "assumptions", "require", "at"),
      s"$path: expected exactly id, assumptions, require and at"
    )
    def string(v: Any): String = v match
      case s: String if s.trim.nonEmpty && !s.exists(_.isControl) => s.trim
      case _ => throw IllegalArgumentException(s"$path: expected nonempty single-line text")
    def identifier(key: String): Id =
      val value = string(data(key))
      Id(WorkspaceGraph.iri(value).value)
    val assumptions = data("assumptions") match
      case xs: java.util.List[?] if !xs.isEmpty => xs.asScala.iterator.map(string).toVector
      case _ => throw IllegalArgumentException(s"$path: give at least one assumption as a list")
    val revision =
      "sha256:" + HexFormat.of.formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    Scenario(string(data("id")), revision, assumptions, identifier("require"), identifier("at"))

  def compare(first: Path, second: Path)(
      loadWorkspace: => Either[Problem, Workspace] < Sync
  ): Either[Problem, Plan] < Sync = Sync.defer {
    def capture() = attempt(Vector(read(first), read(second)))
    capture() match
      case Left(problem) => Left(problem)
      case Right(inputs) =>
        loadWorkspace.map { result =>
          for
            workspace <- result
            again <- capture()
            _ <- Either.cond(
              inputs == again,
              (),
              Problem("Scenarios changed during capture. Retry the comparison.")
            )
            plan <- attempt(Planning.compare(workspace, inputs))
          yield plan
        }
  }
