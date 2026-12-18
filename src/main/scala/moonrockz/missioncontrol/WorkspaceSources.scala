package moonrockz.missioncontrol

import caseapp.core.Error as CaseAppError
import caseapp.core.argparser.{ArgParser, SimpleArgParser}
import java.nio.file.{InvalidPathException, Path}

/** A validated `NAME=DIR` folder selection parsed at the CLI boundary. */
final case class NamedPath(name: String, path: Path)

object NamedPath:
  private val validName = "[a-z][a-z0-9-]*"

  def parse(value: String): Either[String, NamedPath] =
    val (name, rest) = value.span(_ != '=')
    if !name.matches(validName) || rest.drop(1).trim.isEmpty then
      Left(s"Expected NAME=DIR with a lowercase name, got '$value'")
    else
      try Right(NamedPath(name, Path.of(rest.tail)))
      catch case e: InvalidPathException => Left(e.getMessage)

  given ArgParser[NamedPath] =
    SimpleArgParser.from[NamedPath]("NAME=DIR") { raw =>
      parse(raw).left.map(msg => CaseAppError.MalformedValue("NAME=DIR", msg))
    }

/** Stable workspace names are independent of where each checkout lives. */
private final case class WorkspaceSources(
    root: Path,
    selected: Vector[WorkspaceSources.Folder] = Vector.empty
):
  import WorkspaceSources.*

  def folders: Vector[Folder] =
    val defaults = Vector(
      Folder(dictionary, root.resolve(dictionary), ".ttl"),
      Folder(".mission-control/impact", root.resolve(".mission-control/impact"), ".ttl"),
      Folder("kb", root.resolve("kb"), ".md")
    )
    val overrides = selected.map(f => f.prefix -> f).toMap
    defaults.map(f => overrides.getOrElse(f.prefix, f)) ++
      selected.filter(_.prefix.startsWith("sources/")).sortBy(_.prefix)

private object WorkspaceSources:
  private val dictionary = ".mission-control/dictionary"
  case class Folder(prefix: String, path: Path, suffix: String, explicit: Boolean = false)

  def fromSelections(
      root: Path,
      dictionaries: List[NamedPath],
      kbs: List[NamedPath]
  ): Either[Problem, WorkspaceSources] =
    val dictFolders = dictionaries.map { np =>
      val prefix = if np.name == "local" then dictionary else s"sources/${np.name}/$dictionary"
      Folder(prefix, np.path, ".ttl", explicit = true)
    }
    val kbFolders = kbs.map { np =>
      val prefix = if np.name == "local" then "kb" else s"sources/${np.name}/kb"
      Folder(prefix, np.path, ".md", explicit = true)
    }
    val selected = (dictFolders ++ kbFolders).toVector
    if selected.map(_.prefix).distinct.size != selected.size then
      Left(Problem("Duplicate source name for the same kind"))
    else Right(WorkspaceSources(root, selected))
