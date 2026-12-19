package moonrockz.missioncontrol

import ujson.{Arr, Bool, Null, Obj, Str}

private object PlanRender:
  private def review(f: Finding): String = f.prediction match
    case Prediction.Unknown                        => "Unknown"
    case Prediction.Conflict | Prediction.Required => "Reassess"
    case _                                         => "No change in scope"

  private def assessment(a: Assessment): Obj =
    Obj(
      "subject" -> a.subject.iri,
      "label" -> a.label,
      "reference" -> a.reference.map(i => Str(i.iri)).getOrElse(Null),
      "revision" -> a.revision.map(Str(_)).getOrElse(Null),
      "outcome" -> a.outcome.map(o => Str(o.toString)).getOrElse(Null),
      "producer" -> a.producer.map(i => Str(i.iri)).getOrElse(Null),
      "acceptedProducers" -> Arr.from(a.accepted.map(i => Str(i.iri))),
      "inputs" -> Arr.from(
        a.inputs.map(i =>
          Obj(
            "subject" -> i.subject.iri,
            "recorded" -> i.recorded.map(Str(_)).getOrElse(Null),
            "current" -> i.current.map(Str(_)).getOrElse(Null)
          )
        )
      ),
      "status" -> a.status.toString,
      "reasons" -> Arr.from(a.reasons.map(Str(_)))
    )

  private def scorecards(cards: Scorecards): Obj =
    Obj(
      "rubric" -> cards.rubric.iri,
      "issues" -> Arr.from(cards.issues.map(Str(_))),
      "domainClarity" -> Obj(
        "resolved" -> cards.resolved,
        "total" -> cards.clarity.size,
        "findings" -> Arr.from(
          cards.clarity.map(f =>
            Obj("subject" -> f.subject.iri, "gap" -> f.gap.map(Str(_)).getOrElse(Null))
          )
        )
      ),
      "verification" -> Obj(
        "total" -> cards.verification.size,
        "observed" -> cards.observed,
        "passed" -> cards.passed,
        "applicable" -> cards.applicable,
        "findings" -> Arr.from(cards.verification.map(assessment))
      )
    )

  private def name(c: Check): String = c.subject.fold(c.id.iri)(_.label)

  def json(plan: Plan): String = report(plan).render()

  def report(plan: Plan): Obj =
    val checks = plan.checks.map { c =>
      Obj(
        "id" -> c.id.iri,
        "subject" -> c.subject.map(s => Render.item(s, "review")).getOrElse(Null),
        "kind" -> (if c.route then "route" else "access"),
        "actors" -> Arr.from(c.actors.map(i => Str(i.iri))),
        "allowsWithout" -> (if c.gap.nonEmpty then Null else Bool(c.allowsWithout)),
        "required" -> (if c.gap.nonEmpty then Null else Bool(c.previouslyRequired)),
        "scopePath" -> Render.path(c.path),
        "gap" -> c.gap.map(Str(_)).getOrElse(Null)
      )
    }
    val forecasts = plan.forecasts.map { f =>
      val s = f.scenario
      Obj(
        "id" -> s.id,
        "revision" -> s.revision,
        "baseline" -> plan.baseline,
        "assumptions" -> Arr.from(s.assumptions.map(Str(_))),
        "edit" -> Obj(
          "at" -> s.at.iri,
          "require" -> s.condition.iri,
          "source" -> f.target.source.map(Str(_)).getOrElse(Null)
        ),
        "buildCost" -> Null,
        "assessments" -> Arr.from(f.assessments.map(assessment)),
        "predictions" -> Arr.from(f.findings.map { finding =>
          Obj(
            "id" -> finding.check.id.iri,
            "prediction" -> finding.prediction.toString,
            "path" -> Render.path(finding.path),
            "gap" -> finding.gap.map(Str(_)).getOrElse(Null),
            "reviewImpact" -> finding.check.subject
              .flatMap(_.review)
              .map(_ => Str(review(finding)))
              .getOrElse(Null)
          )
        })
      )
    }
    Obj(
      "schema" -> "https://moonrockz.github.io/schemas/mission-control/plan/1",
      "baseline" -> Obj(
        "revision" -> plan.baseline,
        "scope" -> Render.item(plan.scope, "review"),
        "condition" -> Render.item(plan.condition, "review"),
        "checks" -> Arr.from(checks),
        "scorecards" -> plan.scorecards.map(scorecards).getOrElse(Null)
      ),
      "forecasts" -> Arr.from(forecasts)
    )

  def text(plan: Plan, selected: Option[Id] = None): String =
    def mark(c: Check) = if selected.contains(c.id) then "> " else "  "
    val lines = Vector.newBuilder[String]
    lines += s"Baseline ${plan.baseline}"
    lines += s"${plan.scope.label}  <${plan.scope.id.iri}>"
    plan.scope.definition.foreach(d => lines += d)
    lines += s"Condition  ${plan.condition.label}  <${plan.condition.id.iri}>"
    plan.scorecards.foreach { cards =>
      lines += s"Baseline scorecards  ${cards.rubric.iri}"
      lines += s"  Domain clarity  ${cards.resolved}/${cards.clarity.size} checks linked to a defined scope"
      cards.clarity.foreach(f => f.gap.foreach(reason => lines += s"    ${f.subject.iri}  $reason"))
      if cards.verification.nonEmpty then
        lines += s"  Verification  ${cards.observed}/${cards.verification.size} observed, ${cards.passed} passed, ${cards.applicable} applicable"
        cards.verification
          .filter(a => a.outcome.isDefined && a.status != Applicability.Applies)
          .foreach { a =>
            lines += s"    ${a.subject.iri}  ${a.reasons.mkString(", ")}"
          }
      lines += "  Combined assessment  " + (if cards.issues.isEmpty then "No gaps in these checks"
                                            else cards.issues.mkString(", "))
    }
    def path(steps: Vector[Dependency]): String =
      (steps.head.prerequisite.iri +: steps.map(_.subject.iri)).mkString(" -> ")
    plan.checks.foreach { c =>
      val state = c.gap.getOrElse {
        if c.route then
          c.subject
            .flatMap(_.observation)
            .fold("No observed result")(o => s"${o.outcome} at ${o.revision}  ${o.evidence.iri}")
        else "Access allowed without this condition"
      }
      val prior = if c.previouslyRequired then "  Already required in baseline" else ""
      val actor = if c.actors.isEmpty then "" else c.actors.map(_.iri).mkString(" (", ", ", ")")
      lines += s"${mark(c)}${name(c)}$actor  $state$prior"
      if c.hasGap then lines += s"    Gap  ${c.id.iri}"
      if c.path.nonEmpty then lines += s"    ${path(c.path)}"
      c.subject.foreach { subject =>
        subject.source.foreach(src => lines += s"    Source  $src")
        if c.route && subject.observation.isEmpty then
          Role.values.foreach { role =>
            val assigned = subject.roles.get(role).fold("unassigned")(_.map(_.iri).mkString(", "))
            lines += s"    $role  $assigned"
          }
      }
    }
    plan.forecasts.foreach { f =>
      val s = f.scenario
      lines += s"\nForecast ${s.id}  ${s.revision}"
      lines += s"  Require ${plan.condition.label} at ${f.target.label}  <${s.at.iri}>"
      f.target.source.foreach(src => lines += s"  Source  $src")
      s.assumptions.foreach(a => lines += s"  Assume  $a")
      f.findings.foreach { finding =>
        val c = finding.check
        lines += s"${mark(c)}${name(c)}  ${finding.prediction}"
        finding.gap.foreach(reason => lines += s"    $reason")
        if finding.path.nonEmpty then lines += s"    ${path(finding.path)}"
        c.subject
          .flatMap(_.review)
          .foreach(id => lines += s"    Review scope  ${id.iri}  ${review(finding)}")
      }
      if f.assessments.nonEmpty then lines += "  Prior evidence"
      f.assessments.foreach { a =>
        val outcome = a.outcome.fold("")(o => s" ($o)")
        lines += s"    ${a.label}$outcome  ${a.status}"
        a.reference.foreach { id =>
          val producer = a.producer.fold("")(p => s" from ${p.iri}")
          val revision = a.revision.fold("")(r => s" at $r")
          lines += s"      ${id.iri}$revision$producer"
        }
        a.reasons.foreach(reason => lines += s"      $reason")
      }
    }
    lines += "\nBuild cost unknown. Forecasts do not establish enforcement or grant approval."
    lines.result().mkString("\n")
