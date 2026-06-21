
2026-06-15 17:38:03

`@Autowired` 是 Spring 框架中最核心、最常用的依赖注入（DI）注解。

### 一、 `@Autowired` 的作用
**核心作用：自动装配 Bean。** 
它告诉 Spring 容器：“请在容器中帮我找到这个类型的依赖，并赋值给这个变量/参数”，从而消除手动 `new` 对象或手动查找 Bean 的代码。

**它可以标注在哪里？**
1.  **属性上**：最常见（但不推荐）的用法。
2.  **构造器上**：Spring 官方**强烈推荐**的用法。
3.  **Setter 方法上**：替代 XML 中的 property 配置。
4.  **普通方法上**：较少见，可以一次注入多个依赖。

**查找规则（装配逻辑）：**
1.  **先按类型**：在容器中查找匹配该类型的 Bean。
2.  **再按名称**：如果同类型找到多个，会根据属性名（或参数名）去匹配 Bean 的名称。
3.  **配合 `@Qualifier`**：如果按名称依然无法唯一确定，可以使用 `@Qualifier("beanName")` 显式指定要注入哪个 Bean。

### 二、 `@Autowired` 的优缺点

#### 优点
1.  **极大简化代码**：省去了写 Setter 方法或构造器的麻烦，看起来非常清爽。
2.  **降低耦合**：调用方不需要知道依赖的具体实现类，只需要声明接口类型即可，由 Spring 容器负责对接。

#### 缺点（为什么不推荐在属性上用 @Autowired？）

1.  **无法脱离 Spring 容器实例化（紧耦合）**：
    如果你直接 `new MyClass()`，其内部 `@Autowired` 的属性全部是 `null`，极易引发 NPE。这导致你的类必须依赖 Spring 容器才能正常工作，无法独立使用或测试。
2.  **无法声明为 `final`（破坏不可变性）**：
    只能标注在非 final 属性上，这意味着依赖可以在运行时被反射修改，无法保证对象创建后状态不可变，存在线程安全隐患。
3.  **掩盖设计坏味道（隐藏了过多的依赖）**：
    如果一个类有 20 个 `@Autowired` 属性，代码看起来还是短短的 20 行。但如果用构造器注入，构造器就要写 20 个参数，这会**倒逼开发者意识到类太臃肿了，违反了单一职责原则**，从而去重构。
4.  **容易导致 NPE（启动时不报错）**：
    如果设置 `@Autowired(required = false)`，当容器中没有对应 Bean 时不会报错，属性为 null。后续代码如果不做判空直接调用，就会在运行期抛出 `NullPointerException`。

### 三、 `@Autowired` 的底层原理

Spring 是如何实现自动注入的？
核心在于 **`AutowiredAnnotationBeanPostProcessor`**（一个 Bean 后置处理器）和 **反射机制**。

整个过程可以分为三个核心阶段：

#### 1. 元数据扫描阶段
在 Spring 容器启动时，当准备创建一个 Bean 实例前，`AutowiredAnnotationBeanPostProcessor` 会拦截该 Bean 的 Class 元数据。
*   它会扫描类中所有被 `@Autowired`（以及 `@Value`）标注的字段和方法。
*   将这些信息封装成 `InjectionMetadata`（注入元数据）对象，并缓存在 Spring 中。

#### 2. 依赖解析与查找阶段
当 Bean 实例化后（构造器执行完毕，对象已创建），Spring 开始进行属性填充。此时触发注入逻辑：
*   对于每一个需要注入的依赖，Spring 会调用 `DefaultListableBeanFactory.doResolveDependency()` 方法去容器中找 Bean。
*   **匹配算法**：
    1.  按类型找：如果在容器中找到了唯一匹配的 Bean，直接返回。
    2.  多个匹配处理：如果找到多个同类型的 Bean，Spring 会尝试按名称匹配（即看哪个 Bean 的名字和 `@Autowired` 标注的属性名一致）。
    3.  `@Qualifier` 处理：如果有 `@Qualifier`，则按 `@Qualifier` 指定的名称精确查找。
    4.  如果最终找不到，且 `required=true`（默认），抛出 `NoSuchBeanDefinitionException`；若 `required=false`，返回 `null`。

#### 3. 反射注入阶段
找到目标 Bean 后，Spring 利用 Java 的**反射机制**强行将值设进去：
*   **属性注入**：通过 `Field.set(targetObj, injectedBean)` 突破 private 访问控制，直接赋值。
*   **方法注入**：通过 `Method.invoke(targetObj, injectedBean)` 调用 Setter 或普通方法。

### 四、 最佳实践：现在该用什么？

鉴于属性注入 `@Autowired` 的诸多缺点，Spring 官方从 4.3 版本开始强烈推荐**构造器注入**。

#### 推荐写法：构造器注入 + Lombok

```java
@Service
@RequiredArgsConstructor // Lombok 注解，为所有 final 字段生成构造器
public class OrderService {
    
    private final UserService userService; // 声明为 final，不可变
    private final PaymentService paymentService; // 声明为 final，不可变
    
    // 不需要写 @Autowired！Spring 4.3+ 如果只有一个构造器，会自动注入
}
```
#### 为什么构造器注入更好？
1.  **允许 `final` 修饰**：保证了依赖不可变，对象创建完成时已经是完备状态，线程安全。
2.  **脱离容器也能用**：不依赖 Spring 容器，你可以直接 `new OrderService(userService, paymentService)` 进行单元测试。
3.  **防止循环依赖**：如果 A 依赖 B，B 依赖 A，使用构造器注入在 Spring 启动时会直接抛出 `BeanCurrentlyInCreationException`，**尽早暴露错误**。而属性注入 `@Autowired` 默认是允许循环依赖的（通过三级缓存的早期引用），这容易埋下运行时的隐患。
4.  **代码健壮性**：如果依赖太多，构造器参数会爆炸，强迫你重构，这符合单一职责原则。

### 快速开始（示例）

通过一个常见的业务场景——**创建订单**，来演示 `@Autowired` 的不同注入方式，以及如何解决多实现类冲突的问题。

#### 场景准备：定义两个服务
首先，我们有两个需要被注入的 Bean：`UserService` 和 `InventoryService`。
```java
// 1. 用户服务
@Service
public class UserService {
    public String getUserName(Long userId) {
        return "用户张三";
    }
}
// 2. 库存服务
@Service
public class InventoryService {
    public boolean deductStock(String productId, int count) {
        System.out.println("扣减库存成功");
        return true;
    }
}
```

#### 例子一：属性注入（最常见，但不推荐）

直接在属性上标注 `@Autowired`，Spring 会通过反射将依赖注入。

```java
@Service
public class OrderService {
    
    // 直接在属性上标注
    @Autowired
    private UserService userService;
    
    @Autowired
    private InventoryService inventoryService;
    public void createOrder(Long userId, String productId) {
        String userName = userService.getUserName(userId);
        inventoryService.deductStock(productId, 1);
        System.out.println(userName + " 的订单创建成功！");
    }
}
```

**缺点**：代码看似最简洁，但无法声明为 `final`，类与 Spring 容器强耦合，无法脱离 Spring 独立 `new` 对象进行单元测试。

#### 例子二：构造器注入（Spring 官方强烈推荐！！！）

通过构造方法传入依赖，允许将字段声明为 `final`。**如果只有一个构造器，Spring 4.3+ 可以省略 `@Autowired` 注解。**

```java
@Service
public class OrderService {
    
    // 声明为 final，保证不可变，线程安全
    private final UserService userService;
    private final InventoryService inventoryService;
    // 唯一的构造器，@Autowired 可以省略
    // @Autowired 
    public OrderService(UserService userService, InventoryService inventoryService) {
        this.userService = userService;
        this.inventoryService = inventoryService;
    }
    public void createOrder(Long userId, String productId) {
        String userName = userService.getUserName(userId);
        inventoryService.deductStock(productId, 1);
        System.out.println(userName + " 的订单创建成功！");
    }
}
```

**构造器注入 + Lombok 极简写法（行业标配）：**
```java
@Service
@RequiredArgsConstructor // Lombok 自动生成包含 final 字段的构造器
public class OrderService {
    
    private final UserService userService;
    private final InventoryService inventoryService;
    public void createOrder(Long userId, String productId) {
        // 直接使用，代码极度清爽
        String userName = userService.getUserName(userId);
        inventoryService.deductStock(productId, 1);
        System.out.println(userName + " 的订单创建成功！");
    }
}
```

#### 例子三：Setter 注入（适用于可选依赖）

在 Setter 方法上标注 `@Autowired`。如果容器中找不到该 Bean，可以通过 `@Autowired(required = false)` 允许不注入。

```java
@Service
public class OrderService {
    
    private UserService userService;
    private InventoryService inventoryService;
    @Autowired
    public void setUserService(UserService userService) {
        this.userService = userService;
    }
    @Autowired(required = false) // 如果容器里没有 InventoryService，不会报错，属性为 null
    public void setInventoryService(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }
}
```

#### 例子四：使用 @Qualifier 处理多个同类型 Bean

假设 `UserService` 有两个实现类：`NormalUserService` 和 `VipUserService`，都标注了 `@Service`。
```java
@Service
public class NormalUserService implements UserService { ... }
@Service
public class VipUserService implements UserService { ... }
```

此时，如果直接使用 `@Autowired`，Spring 不知道该注入哪一个，启动会报错：`NoUniqueBeanDefinitionException`。

**解决方案：使用 `@Qualifier` 指定名称**

配合属性注入：
```java
@Service
public class OrderService {
    
    @Autowired
    @Qualifier("vipUserService") // 明确指定注入名为 vipUserService 的 Bean
    private UserService userService;
}
```

配合构造器注入（推荐）：
```java
@Service
@RequiredArgsConstructor
public class OrderService {
    
    // 在参数上使用 @Qualifier
    private final UserService userService;
    // 手写构造器时使用
    public OrderService(@Qualifier("vipUserService") UserService userService) {
        this.userService = userService;
    }
}
```


