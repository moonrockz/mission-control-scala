package moonrockz.missioncontrol

import java.nio.file.Path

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

  def split(args: List[String]): (List[String], Vector[Folder]) =
    val (command, options) = args.span(arg => arg != "--dictionary" && arg != "--kb")
    val selected = options
      .grouped(2)
      .map {
        case List(flag @ ("--dictionary" | "--kb"), value) =>
          val (name, rest) = value.span(_ != '=')
          require(
            name.matches("[a-z][a-z0-9-]*") && rest.drop(1).trim.nonEmpty,
            s"Expected $flag NAME=DIR with a lowercase name"
          )
          val kind = if flag == "--kb" then "kb" else dictionary
          val prefix = if name == "local" then kind else s"sources/$name/$kind"
          Folder(
            prefix,
            Path.of(rest.tail),
            if flag == "--kb" then ".md" else ".ttl",
            explicit = true
          )
        case _ => throw IllegalArgumentException("Expected --dictionary NAME=DIR or --kb NAME=DIR")
      }
      .toVector
    require(
      selected.map(_.prefix).distinct.size == selected.size,
      "Duplicate source name for the same kind"
    )
    (command, selected)
