package moonrockz.missioncontrol

import ujson.{Arr, Null, Obj, Str, Value}

object Render:
  private def identity(s: Subject): Obj =
    Obj(
      "id" -> s.id.iri,
      "label" -> s.label,
      "definition" -> s.definition.map(Str(_)).getOrElse(Null)
    )

  def errorJson(p: Problem): String =
    Obj("error" -> p.message, "candidates" -> Arr.from(p.candidates.map(identity))).render()

  def errorText(p: Problem): String =
    (p.message +: p.candidates.map(s => s"  ${s.id.iri}  ${s.definition.getOrElse(s.label)}"))
      .mkString("\n")

  private[missioncontrol] def item(s: Subject, reviewKey: String = "reviewToReassess"): Obj =
    val data = identity(s)
    s.trace.foreach { kind =>
      data("trace") = kind match
        case Trace.Requirement                                     => Obj("kind" -> "requirement")
        case Trace.PlannedCheck                                    => Obj("kind" -> "plannedCheck")
        case Trace.ImplementationClaim(revision, evidence, limits) =>
          Obj(
            "kind" -> "implementationClaim",
            "revision" -> revision,
            "evidenceRef" -> evidence,
            "limits" -> limits.map(Str(_)).getOrElse(Null)
          )
    }
    data("source") = s.source.map(Str(_)).getOrElse(Null)
    data("route") = s.route
    data(reviewKey) = s.review.map(i => Str(i.iri)).getOrElse(Null)
    data("roles") = Obj.from(Role.values.toVector.map { role =>
      role.toString -> Arr.from(s.roles.getOrElse(role, Vector.empty).map(i => Str(i.iri)))
    })
    data("observation") = s.observation
      .map { o =>
        Obj("outcome" -> o.outcome.toString, "revision" -> o.revision, "evidence" -> o.evidence.iri)
      }
      .getOrElse(Null)
    data

  private def difference(c: Comparison): Option[(Vector[String], Vector[String])] =
    c.reports match
      case Vector(a, b) =>
        val left = c.ids(a)
        val right = c.ids(b)
        Some(
          ((left -- right).map(_.iri).toVector.sorted, (right -- left).map(_.iri).toVector.sorted)
        )
      case _ => None

  private[missioncontrol] def path(steps: Vector[Dependency]): Arr =
    Arr.from(
      steps.map(e =>
        Obj(
          "subject" -> e.subject.iri,
          "predicate" -> e.predicate.iri,
          "prerequisite" -> e.prerequisite.iri,
          "source" -> e.source
        )
      )
    )

  def json(c: Comparison): String =
    val results = c.reports.map { r =>
      val effects = r.effects.map { effect =>
        val data = item(effect.subject)
        data("path") = path(effect.path)
        data
      }
      Obj(
        "root" -> item(r.root),
        "dependents" -> Arr.from(effects),
        "baselineRoutes" -> Obj(
          "total" -> r.routes.size,
          "observed" -> r.observed,
          "passed" -> r.passed
        )
      )
    }
    val gaps = c.reports.headOption.toVector.flatMap(_.gaps).map { g =>
      Obj("subject" -> g.subject.iri, "reason" -> g.reason, "source" -> g.source)
    }
    val diff: Value = difference(c)
      .map { (a, b) =>
        Obj("onlyFirst" -> Arr.from(a.map(Str(_))), "onlySecond" -> Arr.from(b.map(Str(_))))
      }
      .getOrElse(Null)
    Obj(
      "schema" -> "https://moonrockz.github.io/schemas/mission-control/impact/1",
      "baseline" -> c.baseline,
      "reports" -> Arr.from(results),
      "difference" -> diff,
      "workspaceGaps" -> Arr.from(gaps)
    ).render()

  def text(c: Comparison): String =
    val lines = Vector.newBuilder[String]
    lines += s"Baseline ${c.baseline}"
    lines += "Potential impact from explicit dependencies. Results describe the baseline."
    def details(s: Subject): Unit =
      s.source.foreach(path => lines += s"    Source  $path")
      s.trace.foreach {
        case Trace.Requirement  => ()
        case Trace.PlannedCheck =>
          lines += "    Planned check. The plan records no observed outcome."
        case Trace.ImplementationClaim(revision, evidence, limits) =>
          lines += s"    Implementation claim at $revision  $evidence"
          limits.foreach(v => lines += s"    Limits  $v")
      }
      s.review.foreach(id => lines += s"    Review to reassess  ${id.iri}")
      if s.route then
        lines += s.observation.fold("    No observed result")(o =>
          s"    ${o.outcome} at ${o.revision}  ${o.evidence.iri}"
        )
      Role.values.foreach(role =>
        s.roles.get(role).foreach(ids => lines += s"    $role  ${ids.map(_.iri).mkString(", ")}")
      )
    c.reports.foreach { r =>
      lines += s"\n${r.root.label}  <${r.root.id.iri}>"
      r.root.definition.foreach(v => lines += s"  $v")
      details(r.root)
      val labels = (r.root +: r.effects.map(_.subject)).map(s => s.id -> s.label).toMap
      r.effects.foreach { effect =>
        val s = effect.subject
        lines += s"  ${s.label}  <${s.id.iri}>"
        if s.trace.isDefined then
          val edge = effect.path.last
          val target = labels(edge.prerequisite)
          lines += s"    ${s.label} ${edge.predicate.iri.stripPrefix(WorkspaceGraph.ns)} $target  (${edge.source})"
        else lines += "    " + (r.root.id.iri +: effect.path.map(_.subject.iri)).mkString(" -> ")
        details(s)
      }
      if r.effects.isEmpty then lines += "  No declared dependents found."
      if r.routes.nonEmpty then
        lines += s"  Publishing routes  ${r.observed}/${r.routes.size} observed, ${r.passed} passed"
    }
    difference(c).foreach { (first, second) =>
      lines += "\nOnly in first scope  " + (if first.isEmpty then "none" else first.mkString(", "))
      lines += "Only in second scope  " + (if second.isEmpty then "none" else second.mkString(", "))
    }
    c.reports.headOption.foreach(
      _.gaps.foreach(g => lines += s"Workspace gap  ${g.subject.iri}  ${g.reason}  (${g.source})")
    )
    lines.result().mkString("\n")
