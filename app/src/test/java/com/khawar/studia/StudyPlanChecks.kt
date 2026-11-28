package com.khawar.studia.data
import java.time.LocalDate
import kotlin.random.Random

fun main() {
    val today = LocalDate.of(2026, 11, 28)
    fun topic(id: String) = Topic(id, id)
    fun times(s: Subject) = s.topics.map(StudyPlan::topic)
    fun invariant(s: Subject) { check(s.topics.all { StudyPlan.topic(it) >= StudyPlan.logged(it) && (if (it.status == Status.DONE) StudyPlan.topic(it) == StudyPlan.logged(it) else StudyPlan.topic(it) > 0) }); if (s.topics.isNotEmpty()) check(times(s).sum() == StudyPlan.target(s)) }
    val seed = Subject("s", "Math", exam = today.plusDays(20).toString(), targetHours = 40)
    check(StudyPlan.pace(seed, today) == 2.0)
    val a = StudyPlan.add(seed, (1..4).map { topic("$it") }); invariant(a)
    check(times(a) == listOf(600,600,600,600)); check(StudyPlan.pace(a,today)==2.0)
    val sequential = (1..4).fold(seed) { s, i -> StudyPlan.add(s,listOf(topic("$i"))) }
    check(times(sequential) == times(a))
    val edited = StudyPlan.editTopic(a,"1",900); invariant(edited); check(StudyPlan.target(edited)==2700)
    val scaled = StudyPlan.setTarget(edited,5400); invariant(scaled); check(times(scaled)==listOf(1800,1200,1200,1200))
    val default = StudyPlan.add(Subject("x","X"),listOf(topic("a"),topic("b"))); invariant(default); check(times(default)==listOf(180,180))
    check(StudyPlan.target(StudyPlan.add(default,listOf(topic("c"))))==540)
    val deleted = StudyPlan.deleteTopic(scaled,"1"); invariant(deleted); check(StudyPlan.target(deleted)==3600)
    check(StudyPlan.target(listOf("2","3","4").fold(deleted,StudyPlan::deleteTopic))==0)
    check(StudyPlan.pace(seed,today.plusDays(20))==0.0); check(StudyPlan.pace(seed,today.plusDays(21))==0.0)
    check(StudyPlan.pace(seed.copy(exam=null),today)==null)
    check(StudyPlan.pace(Subject("z","Z",exam=seed.exam),today)==0.0)
    check(runCatching { StudyPlan.editTopic(a,"1",0) }.isFailure)
    check(runCatching { StudyPlan.setTarget(a,3) }.isFailure)
    check(runCatching { StudyPlan.normalize(a.copy(planMinutes=1)) }.isFailure)
    val migrated = StudyPlan.normalize(seed.copy(topics=listOf(topic("a").copy(estHours=1),topic("b").copy(estHours=3))))
    invariant(migrated); check(times(migrated)==listOf(600,1800)); check(StudyPlan.normalize(migrated)==migrated)
    check(StudyPlan.allocate(61,listOf(1.0,1.0,1.0))==listOf(21,20,20))
    check(StudyPlan.allocate(2,listOf(1.0,1000.0))==listOf(1,1))
    for (m in listOf(0,1,59,60,61,2399,Int.MAX_VALUE)) check(StudyPlan.parseTime(StudyPlan.formatTime(m))==m)
    for (s in listOf("-1","0:60","a","1:","99999999999999999")) check(StudyPlan.parseTime(s)==null)
    // Actuals are derived from sessions, not from stale cached values.
    fun actuals(s: Subject, vararg logs: Session) = StudyPlan.normalize(AppData(subjects = listOf(s), sessions = logs.toList())).subjects.single()
    fun log(id: String, topic: String?, minutes: Int) = Session(id, "s", topic, 0, minutes)
    fun status(s: Subject, id: String, value: Status) = s.copy(topics = s.topics.map { if (it.id == id) it.copy(status = value) else it })
    val partial = actuals(a, log("p", "1", 360)); invariant(partial)
    check(StudyPlan.target(partial) == 2400 && StudyPlan.pace(partial, today) == 2.0)
    val closed = actuals(status(partial, "1", Status.DONE), log("p", "1", 360)); invariant(closed)
    check(times(closed) == listOf(360,600,600,600) && StudyPlan.target(closed) == 2160 && StudyPlan.pace(closed, today) == 1.5)
    val over = actuals(closed, log("p", "1", 360), log("q", "2", 720)); invariant(over)
    check(times(over) == listOf(360,720,600,600) && StudyPlan.target(over) == 2280 && StudyPlan.pace(over, today) == 1.6)
    check(runCatching { StudyPlan.editTopic(over,"2",719) }.isFailure)
    check(runCatching { StudyPlan.editTopic(over,"1",361) }.isFailure)
    check(runCatching { StudyPlan.setTarget(over,1081) }.isFailure)
    val constrained = StudyPlan.setTarget(over,1680); invariant(constrained)
    check(times(constrained) == listOf(360,720,300,300))
    val zero = actuals(status(a,"1",Status.DONE)); invariant(zero); check(times(zero).first()==0)
    val reopened = actuals(status(zero,"1",Status.TODO)); invariant(reopened); check(times(reopened).first()==1)
    val allDone = actuals(a.copy(topics=a.topics.map { it.copy(status=Status.DONE) })); invariant(allDone)
    check(StudyPlan.target(allDone)==0 && StudyPlan.pace(allDone,today)==0.0)
    check(runCatching { StudyPlan.setTarget(allDone,60) }.isFailure)
    check(StudyPlan.target(StudyPlan.add(allDone,listOf(topic("5"))))==1)
    val discarded = actuals(over, log("p", "1", 240)); invariant(discarded)
    check(times(discarded)==listOf(240,720,600,600))
    val extraClosed = actuals(closed, log("p", "1", 360), log("p2", "1", 60)); invariant(extraClosed)
    check(times(extraClosed).first()==420 && StudyPlan.pace(extraClosed,today)==1.5)
    val unrelated = actuals(a, log("u",null,300), Session("other","other","1",0,1200)); invariant(unrelated)
    check(unrelated.unassignedLoggedMinutes==300 && StudyPlan.target(unrelated)==2400 && StudyPlan.logged(unrelated.topics.first())==0)
    val subjectOnly = actuals(seed.copy(targetHours=1),log("u",null,180)); check(StudyPlan.target(subjectOnly)==60)
    val migratedActual = actuals(seed.copy(topics=listOf(topic("a").copy(status=Status.DONE),topic("b"))),log("old","a",120)); invariant(migratedActual)
    check(times(migratedActual)==listOf(120,1200))
    check(actuals(migratedActual,log("old","a",120))==migratedActual)
    // Exact issue examples and history retention after deleting the last topic.
    val three = StudyPlan.add(seed.copy(targetHours=60), listOf(topic("A"),topic("B"),topic("C")))
    val loggedThree = actuals(three,log("a","A",900),log("b","B",300))
    check(times(StudyPlan.setTarget(loggedThree,1800))==listOf(900,450,450))
    check(StudyPlan.minimumTarget(loggedThree)==1201)
    check(runCatching { StudyPlan.setTarget(loggedThree,1200) }.isFailure)
    check(times(StudyPlan.setTarget(loggedThree,1201))==listOf(900,300,1))
    val one = StudyPlan.add(seed,listOf(topic("only")))
    val history = AppData(subjects=listOf(actuals(one,log("history","only",600))),sessions=listOf(log("history","only",600)))
    val afterDelete = StudyPlan.normalize(history.copy(subjects=history.subjects.map { StudyPlan.deleteTopic(it,"only") },sessions=history.sessions.map { it.copy(topicId=null) }))
    check(StudyPlan.target(afterDelete.subjects.single())==0)
    check(afterDelete.sessions.single().minutes==600 && afterDelete.subjects.single().unassignedLoggedMinutes==600)
    check(StudyPlan.pace(afterDelete.subjects.single(),today)==0.0)
    check(StudyPlan.normalize(afterDelete)==afterDelete)
    check(StudyPlan.target(StudyPlan.setTarget(afterDelete.subjects.single(),60))==60)
    val insertedClosed = StudyPlan.add(closed.copy(topics=closed.topics),listOf(topic("new")))
    check(StudyPlan.target(insertedClosed)==StudyPlan.target(closed) && times(insertedClosed).first()==360)
    val completedWithActuals = actuals(status(one,"only",Status.DONE),log("h","only",600))
    val inserted = StudyPlan.add(completedWithActuals,listOf(topic("new")))
    check(times(inserted)==listOf(600,1) && StudyPlan.target(inserted)==601)
    // Verify the exact example in section 8, including all final actuals.
    val bDone = actuals(status(over,"2",Status.DONE),log("p","1",360),log("q","2",720))
    check(StudyPlan.target(bDone)==2280 && StudyPlan.remaining(bDone)==1200 && StudyPlan.pace(bDone,today)==1.0)
    val cDone = actuals(status(bDone,"3",Status.DONE),log("p","1",360),log("q","2",720),log("r","3",480))
    check(StudyPlan.target(cDone)==2160 && StudyPlan.remaining(cDone)==600 && StudyPlan.pace(cDone,today)==0.5)
    val dDone = actuals(status(cDone,"4",Status.DONE),log("p","1",360),log("q","2",720),log("r","3",480),log("s","4",540))
    check(StudyPlan.target(dDone)==2100 && StudyPlan.remaining(dDone)==0 && StudyPlan.pace(dDone,today)==0.0)
    // Independent monotone bisection oracle for the continuous constrained solution.
    // Discrete largest-remainder outputs must differ by less than one minute.
    fun checkProportional(out: List<Int>, total: Int, weights: List<Double>, floors: List<Int>) {
        var lo=0.0; var hi=total / weights.minOrNull()!!
        repeat(75) {
            val mid=(lo+hi)/2
            if (weights.indices.sumOf { maxOf(floors[it].toDouble(), mid*weights[it]) } > total) hi=mid else lo=mid
        }
        val quota=weights.indices.map { maxOf(floors[it].toDouble(), ((lo+hi)/2)*weights[it]) }
        check(out.indices.all { kotlin.math.abs(out[it]-quota[it]) < 1.000001 })
    }
    val random=Random(42)
    repeat(10000) {
        val n=random.nextInt(1,80); val total=random.nextInt(n,1000000)
        val weights=List(n){random.nextDouble(0.01,100000.0)}
        val out=StudyPlan.allocate(total,weights)
        val floors = List(n) { random.nextInt(0,100) }; val constrainedTotal = floors.sum() + random.nextInt(0,1000000)
        val bounded = StudyPlan.allocate(constrainedTotal,weights,floors)
        check(bounded.sum()==constrainedTotal && bounded.indices.all { bounded[it]>=floors[it] })
        check(out.size==n && out.all{it>0} && out.sum()==total)
        checkProportional(bounded,constrainedTotal,weights,floors)
        checkProportional(out,total,weights,List(n){1})
    }
    // Exercise repeated transitions with real session-derived caches and compare each
    // canonical state to the issue's equations, not just computed target accessors.
    repeat(200) { trial ->
        var subject=StudyPlan.add(seed,(1..4).map { topic("$it") })
        val logs=mutableListOf<Session>()
        repeat(50) { step ->
            val t=subject.topics.random(random)
            when(random.nextInt(5)) {
                0 -> logs.add(log("$trial-$step",t.id,random.nextInt(1,721)))
                1 -> subject=status(subject,t.id,if(t.status==Status.DONE) Status.TODO else Status.DONE)
                2 -> if(logs.isNotEmpty()) logs.removeAt(random.nextInt(logs.size))
                3 -> if(t.status!=Status.DONE) subject=StudyPlan.editTopic(subject,t.id,maxOf(1,t.loggedMinutes)+random.nextInt(0,600))
                4 -> if(subject.topics.any{it.status!=Status.DONE}) subject=StudyPlan.setTarget(subject,StudyPlan.minimumTarget(subject)+random.nextInt(0,3600))
            }
            subject=actuals(subject,*logs.toTypedArray())
            invariant(subject)
            check(subject.planMinutes==subject.topics.sumOf{it.planMinutes!!})
            check(subject.topics.all { t -> t.planMinutes!! >= t.loggedMinutes &&
                if (t.status == Status.DONE) t.planMinutes == t.loggedMinutes else t.planMinutes > 0 })
            check(subject.topics.all{it.loggedMinutes==logs.filter{l->l.topicId==it.id}.sumOf{l->l.minutes}})
            val unfinished=subject.topics.filter{it.status!=Status.DONE}.sumOf{it.planMinutes!!}
            check(StudyPlan.remaining(subject)==unfinished)
            check(kotlin.math.abs(StudyPlan.pace(subject,today)!!-unfinished/1200.0)<1e-10)
            check(actuals(subject,*logs.toTypedArray())==subject)
        }
    }
    println("PASS: deterministic planning, migration, validation, time parsing and 20,000 randomized allocations checked against an independent oracle; 10,000 randomized state transitions")
}
