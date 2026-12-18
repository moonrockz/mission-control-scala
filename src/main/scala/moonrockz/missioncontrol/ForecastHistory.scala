package moonrockz.missioncontrol

import java.nio.file.Path
import kyo.{<, Sync}
import scala.util.control.NonFatal
import ujson.{Arr, Obj, Str}

private object ForecastHistory:
  private def observation(check: Check) = check.subject.flatMap(_.observation)

  private def changes(before: Plan, after: Plan): Vector[String] =
    val old = before.checks.map(c => c.id -> c).toMap
    val current = after.checks.map(c => c.id -> c).toMap
    val checks = (old.keySet ++ current.keySet).toVector.sortBy(_.iri).flatMap { id =>
      val prior = old.get(id)
      val next = current.get(id)
      def describe(check: Option[Check]): String = check match
        case None    => "Outside scope"
        case Some(c) =>
          observation(c)
            .map(o => s"${o.outcome} at ${o.revision} <${o.evidence.iri}>")
            .getOrElse(c.gap.getOrElse(if c.route then "No observed result" else "Access rule"))
      Option.when(prior != next) {
        val change = if describe(prior) == describe(next) then "Check details changed"
        else s"${describe(prior)} -> ${describe(next)}"
        val missing =
          if prior.flatMap(observation).isDefined && next.flatMap(observation).isEmpty then
            " (previous evidence unavailable in this comparison)"
          else ""
        s"${id.iri}  $change$missing"
      }
    }
    val effects = before.forecasts.zip(after.forecasts).flatMap { (a, b) =>
      val prior = a.findings.map(f => f.check.id -> f.prediction).toMap
      b.findings.flatMap { finding =>
        prior.get(finding.check.id).filter(_ != finding.prediction).map { previous =>
          s"${b.scenario.id}  ${finding.check.id.iri}  $previous -> ${finding.prediction}"
        }
      }
    }
    val evidence = before.forecasts.zip(after.forecasts).flatMap { (a, b) =>
      val prior = a.assessments.map(item => item.subject -> item).toMap
      val current = b.assessments.map(item => item.subject -> item).toMap
      (prior.keySet ++ current.keySet).toVector.sortBy(_.iri).flatMap { id =>
        val oldItem = prior.get(id)
        val newItem = current.get(id)
        Option.when(oldItem != newItem) {
          val from = oldItem.fold("Unassessed")(_.status.toString)
          val to =
            newItem.fold("Unassessed")(item => s"${item.status}  ${item.reasons.mkString(", ")}")
          s"${b.scenario.id}  ${id.iri}  Evidence $from -> $to"
        }
      }
    }
    val scope =
      Option.when(before.scope != after.scope)("Scope details changed for " + after.scope.id.iri)
    val condition = Option.when(before.condition != after.condition)(
      "Condition details changed for " + after.condition.id.iri
    )
    val result = checks ++ effects ++ evidence ++ scope ++ condition
    if result.nonEmpty then result
    else Vector("Baseline changed. Check details and predictions unchanged.")

  private final case class Version(number: Int, plan: Plan, delta: Vector[String]):
    private val routes = plan.checks.filter(_.route)
    private val results = routes.flatMap(observation)
    private val passed = results.count(_.outcome == Outcome.Passed)

    def data(detail: Boolean): Obj =
      val entry = Obj(
        "version" -> number,
        "baseline" -> plan.baseline,
        "coverage" -> Obj("routes" -> routes.size, "observed" -> results.size, "passed" -> passed),
        "changes" -> Arr.from(delta.map(Str(_)))
      )
      if detail then entry("plan") = PlanRender.report(plan)
      entry

    def text(detail: Boolean): String =
      val counts = s"${results.size}/${routes.size} observed, $passed passed"
      val headline = s"Version $number  ${plan.baseline}  $counts"
      val summary = (headline +: delta.map("  " + _)).mkString("\n")
      if detail then summary + "\n" + PlanRender.text(plan) else summary

  private def render(plans: Vector[Plan], selected: Option[Int], json: Boolean): String =
    val indices = selected.fold(plans.indices.toVector)(i => Vector(i - 1))
    val entries = indices.map { i =>
      val delta = if i == 0 then Vector.empty else changes(plans(i - 1), plans(i))
      Version(i + 1, plans(i), delta)
    }
    if json then
      Obj(
        "schema" -> "https://moonrockz.github.io/schemas/mission-control/forecast-history/1",
        "versions" -> Arr.from(entries.map(_.data(selected.isDefined)))
      ).render()
    else entries.map(_.text(selected.isDefined)).mkString("\n")

  def save(
      root: WorkspaceSources,
      directory: Path,
      prior: Vector[Plan],
      plan: Plan,
      json: Boolean
  ): Either[Problem, String] < Sync =
    ForecastStore
      .append(directory, root.root, prior.size, plan, root.selected.map(_.path))
      .map(_.map(_ => render(prior :+ plan, Some(prior.size + 1), json)))

  def show(
      directory: Path,
      latest: Boolean,
      number: Option[String],
      json: Boolean
  ): Either[Problem, String] < Sync =
    ForecastStore
      .load(directory)
      .map(_.flatMap { plans =>
        number match
          case None      => Right(render(plans, Option.when(latest)(plans.size), json))
          case Some(raw) => version(raw, plans.size).map(i => render(plans, Some(i), json))
      })

  def version(raw: String, count: Int): Either[Problem, Int] =
    raw.toIntOption
      .filter(i => i > 0 && i <= count)
      .toRight(Problem(s"Choose a saved version from 1 to $count"))

  /** Evaluate the saved inputs without writing. Only reassess may append this result. */
  def preview(root: WorkspaceSources, saved: Plan): Either[Problem, Plan] < Sync =
    WorkspaceReader
      .read(root)
      .map(_.flatMap { workspace =>
        if workspace.baseline == saved.baseline then Right(saved)
        else
          try
            Right(Planning.compare(workspace, saved.forecasts.map(_.scenario), reassessing = true))
          catch
            case NonFatal(e) => Left(Problem("Cannot reassess saved scenarios. " + e.getMessage))
      })

  def reassess(root: WorkspaceSources, directory: Path, json: Boolean): Either[Problem, String] <
    Sync =
    ForecastStore.load(directory).map {
      case Left(problem) => Left(problem)
      case Right(prior)  =>
        preview(root, prior.last).map {
          case Left(problem)                                       => Left(problem)
          case Right(plan) if plan.baseline == prior.last.baseline =>
            Right(render(prior, Some(prior.size), json))
          case Right(plan) => save(root, directory, prior, plan, json)
        }
    }
