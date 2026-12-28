object Counter:
  def first(steps: Array[Int]): Int =
    steps(3)

def count(steps: Array[Int]): Int =
  List(1).map(_ => Counter.first(steps)).sum

@main def main(): Unit =
  move()
  println(count(Array(1, 2)))
