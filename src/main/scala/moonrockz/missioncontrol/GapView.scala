package moonrockz.missioncontrol

import java.nio.file.Path
import kyo.{<, Sync}
import ujson.{Arr, Null, Obj, Str}

/** A bookmark consists of a history, a version and a check IRI. Inspection has no write path. */
private object GapView:
  private def observed(check: Check) = check.subject.flatMap(_.observation)

  private def describe(check: Check): String =
    val result = observed(check).map(o => s"${o.outcome} at ${o.revision}  ${o.evidence.iri}")
    (check.gap.toVector ++ result).mkString("  ") match
      case ""   => if check.route then "No observed result" else "No gap in the access rule"
      case text => text

  private final case class Assignment(agent: Id, sources: Vector[String])
  private def assignments(check: Check, role: Role): Vector[Assignment] =
    check.subject.toVector.flatMap { subject =>
      subject.roles.getOrElse(role, Vector.empty).map { id =>
        Assignment(id, subject.roleSources.get(role).flatMap(_.get(id)).getOrElse(Vector.empty))
      }
    }

  private def update(saved: Check, plan: Plan): String =
    plan.checks.find(_.id == saved.id) match
      case None          => "The check is no longer in scope."
      case Some(current) =>
        val roles =
          Role.values.filter(role => assignments(saved, role) != assignments(current, role))
        val message =
          if roles.isEmpty then "" else s"  Assignments changed for ${roles.mkString(", ")}."
        describe(current) + message

  private final case class Selection(version: Int, plan: Plan, check: Check):
    private val label = check.subject.fold(check.id.iri)(_.label)
    private val alternatives = plan.forecasts.map { forecast =>
      val finding = forecast.findings.find(_.check.id == check.id).get
      forecast.scenario.id -> finding.prediction.toString
    }

    def render(
        plans: Vector[Plan],
        preview: Option[Either[Problem, Plan]],
        compare: Boolean,
        json: Boolean
    ): String =
      val notices = Vector.newBuilder[String]
      if version < plans.size then
        notices += s"Saved version ${plans.size}  ${update(check, plans.last)}"
        notices += s"Use reopen with version ${plans.size} to view that comparison."
      preview.foreach {
        case Left(problem) => notices += s"Workspace unavailable. ${problem.message}"
        case Right(current) if current.baseline == plan.baseline =>
          notices += "The workspace matches the selected version."
        case Right(current) =>
          notices += s"Workspace preview  ${update(check, current)}"
          if current.baseline != plans.last.baseline then
            notices += "Use reassess to record the current workspace as a new version."
      }
      val messages = notices.result()
      if json then
        val data = Obj(
          "schema" -> "https://moonrockz.github.io/schemas/mission-control/gap/1",
          "version" -> version,
          "baseline" -> plan.baseline,
          "selected" -> check.id.iri,
          "label" -> label,
          "reason" -> describe(check),
          "subject" -> check.subject.map(s => Render.item(s, "review")).getOrElse(Null),
          "roles" -> Obj.from(Role.values.toVector.map { role =>
            val agents = assignments(check, role)
            role.toString -> Obj(
              "vacant" -> agents.isEmpty,
              "assignments" -> Arr.from(agents.map { a =>
                Obj("agent" -> a.agent.iri, "sources" -> Arr.from(a.sources.map(Str(_))))
              })
            )
          }),
          "alternatives" -> Arr.from(
            alternatives.map((id, result) => Obj("id" -> id, "prediction" -> result))
          ),
          "latestVersion" -> plans.size,
          "notices" -> Arr.from(messages.map(Str(_)))
        )
        if compare then data("plan") = PlanRender.report(plan)
        data.render()
      else
        val lines = Vector.newBuilder[String]
        lines += s"Version $version  $label  <${check.id.iri}>"
        lines += describe(check)
        check.subject.flatMap(_.source).foreach(source => lines += s"Rule  $source")
        alternatives.foreach((id, prediction) => lines += s"  $id  $prediction")
        Role.values.foreach { role =>
          val agents = assignments(check, role)
          if agents.isEmpty then lines += s"$role  unassigned"
          agents.foreach { a =>
            val sources =
              if a.sources.isEmpty then "source unavailable" else a.sources.mkString(", ")
            lines += s"$role  ${a.agent.iri}  ($sources)"
          }
        }
        lines += "Assignments grant no authority. No one was notified."
        lines ++= messages
        if compare then lines += "\n" + PlanRender.text(plan, Some(check.id))
        else lines += s"Add --compare to return to version $version with this gap selected."
        lines.result().mkString("\n")

  private def select(plans: Vector[Plan], raw: String, id: Id): Either[Problem, Selection] =
    for
      number <- ForecastHistory.version(raw, plans.size)
      plan = plans(number - 1)
      check <- plan.checks
        .find(_.id == id)
        .toRight(Problem(s"Unknown check in version $number. Use the full check IRI."))
      _ <- Either.cond(
        check.hasGap,
        (),
        Problem(s"${id.iri} has no missing or failed result or unresolved rule in version $number.")
      )
    yield Selection(number, plan, check)

  def inspect(
      directory: Path,
      version: String,
      id: Id,
      root: Option[WorkspaceSources],
      compare: Boolean,
      json: Boolean
  ): Either[Problem, String] < Sync =
    ForecastStore.load(directory).map { loaded =>
      loaded.flatMap(plans => select(plans, version, id).map(plans -> _)) match
        case Left(problem)             => Left(problem)
        case Right((plans, selection)) =>
          root match
            case None       => Right(selection.render(plans, None, compare, json))
            case Some(path) =>
              ForecastHistory.preview(path, selection.plan).map { result =>
                Right(selection.render(plans, Some(result), compare, json))
              }
    }
