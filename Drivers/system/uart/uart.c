#include "uart.h"
#include "system.h"
#include "stdio.h"
#include "string.h"
#include <stdarg.h>


#define USART_EN_RX 1
//#if USART_EN_RX     /* 如果使能了接收 */
//extern uint8_t aRxBuffer[];
//static uint8_t USART_RX_CNT = 0; //接收状态标记
//uint8_t RX_len = 0; //接收状态标记

///**
// * @brief       串口X中断服务函数
// * @param       无
// * @retval      无
// */
//void SYS_UART_IRQHandler(void)
//{
//    uint8_t rxdata;
//#if SYS_SUPPORT_OS  /* 如果SYS_SUPPORT_OS为真，则需要支持OS. */
//    OSIntEnter();
//#endif


//    

//#if SYS_SUPPORT_OS  /* 如果SYS_SUPPORT_OS为真，则需要支持OS. */
//    OSIntExit();
//#endif
//}
//#endif




/******************************************************************************************/
/* 加入以下代码, 支持printf函数, 而不需要选择use MicroLIB */
#if 1

#if (__ARMCC_VERSION >= 6010050)            /* 使用AC6编译器时 */
__asm(".global __use_no_semihosting\n\t");  /* 声明不使用半主机模式 */
__asm(".global __ARM_use_no_argv \n\t");    /* AC6下需要声明main函数为无参数格式，否则部分例程可能出现半主机模式 */

#else
/* 使用AC5编译器时, 要在这里定义__FILE 和 不使用半主机模式 */
#pragma import(__use_no_semihosting)

struct __FILE
{
    int handle;
    /* Whatever you require here. If the only file you are using is */
    /* standard output using printf() for debugging, no file handling */
    /* is required. */
};

#endif

/* 不使用半主机模式，至少需要重定义_ttywrch\_sys_exit\_sys_command_string函数,以同时兼容AC6和AC5模式 */
int _ttywrch(int ch)
{
    ch = ch;
    return ch;
}

/* 定义_sys_exit()以避免使用半主机模式 */
void _sys_exit(int x)
{
    x = x;
}

char *_sys_command_string(char *cmd, int len)
{
    return NULL;
}


/* FILE 在 stdio.h里面定义. */
FILE __stdout;

/* MDK下需要重定义fputc函数, printf函数最终会通过调用fputc输出字符串到串口 */
int fputc(int ch, FILE *f)
{
    while ((SYS_UART->SR & 0X40) == 0);     /* 等待上一个字符发送完成 */

    SYS_UART->DR = (uint8_t)ch;             /* 将要发送的字符 ch 写入到DR寄存器 */
    return ch;
}
#endif
/**
 * @brief 系统串口初始化 
 * 
 * @param 1 主频
 * @param 2 波特率
 * 
 * @return  无返回值
 */
 void System_UartInit(uint32_t sclk, uint32_t baudrate)
{
    RCC->APB2ENR |= RCC_APB2ENR_USART1EN;
    RCC->APB2ENR |= RCC_APB2ENR_IOPAEN;

    sys_gpio_set(SYS_UART_TX_PORT, SYS_UART_TX_GPIO,
                 SYS_GPIO_MODE_AF, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口TX脚 模式设置 */
    sys_gpio_set(SYS_UART_RX_PORT, SYS_UART_RX_GPIO,
                 SYS_GPIO_MODE_IN, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口RX脚 必须设置成输入模式 */

    uint32_t temp = (sclk * 1000000 + baudrate / 2) / baudrate;  /* 得到BRR, 采用四舍五入计算 */
    SYS_UART->BRR = temp;//设置波特率
    SYS_UART->CR1 &= ~USART_CR1_PCE_Msk;//无校验
    SYS_UART->CR1 &= ~USART_CR1_M_Msk;//8数据 1停止
    SYS_UART->CR1 |= USART_CR1_TE;//发送使能
    SYS_UART->CR2 &= ~USART_CR2_STOP_Msk;

#if USART_EN_RX  /* 如果使能了接收 */
    /* 使能接收中断 */
    SYS_UART->CR1 |= USART_CR1_RE;
    SYS_UART->CR1 |= 1 << 5;    /* RXNEIE = 1, 接收缓冲区非空中断使能 */
    SYS_UART->CR1 |= USART_CR1_IDLEIE;    /* TCIE = 1, 发送完成中断使能 */
    sys_nvic_init(15, 0, SYS_UART_IRQn, 4); /* 组2，最低优先级 */
#endif

    SYS_UART->CR1 |= USART_CR1_UE;//串口使能
}

/**
 * @brief 串口发送字符函数
 * 
 * @param 1 选择那一个串口
 * @param 2 发送的数据
 * @return 无返回值
 */
void Uart_SendChar(USART_TypeDef * USART,char data)
{
    while((USART->SR & USART_SR_TC) == 0){};
    USART->DR = data;
}

#define RX_BUFFER_SIZE 128
uint8_t rx_buffer[RX_BUFFER_SIZE];

// a_printf 的底层轮询发送函数
void USART1_SendChar(char ch) {
    while (!(USART1->SR & USART_SR_TXE)); // 等待发送寄存器为空
    USART1->DR = ch;
}

// 自定义 a_printf 函数
void a_printf(const char *format, ...) {
    char buf[128]; 
    va_list arg;
    va_start(arg, format);
    // 将格式化内容打印到 buf 中
    int len = vsnprintf(buf, sizeof(buf), format, arg);
    va_end(arg);
    
    // 循环发送
    for (int i = 0; i < len; i++) {
        USART1_SendChar(buf[i]);
    }
    // 等待传输完成 (TC)
    while (!(USART1->SR & USART_SR_TC));
}

void USART1_DMA_Init(void) {
    // 1. 时钟使能
    RCC->APB2ENR |= RCC_APB2ENR_IOPAEN | RCC_APB2ENR_USART1EN;
    RCC->AHBENR  |= RCC_AHBENR_DMA1EN;

    // 2. GPIO 配置
    // PA9 (TX): 复用推挽输出 (1011 -> 0xB)
    GPIOA->CRH &= ~(GPIO_CRH_MODE9 | GPIO_CRH_CNF9);
    GPIOA->CRH |= GPIO_CRH_CNF9_1 | GPIO_CRH_MODE9; 
    // PA10 (RX): 上拉输入
    GPIOA->CRH &= ~(GPIO_CRH_MODE10 | GPIO_CRH_CNF10);
    GPIOA->CRH |= GPIO_CRH_CNF10_1;
    GPIOA->ODR |= GPIO_ODR_ODR10;

    // 3. DMA 配置 (Channel 5)
    DMA1_Channel5->CPAR = (uint32_t)&(USART1->DR);
    DMA1_Channel5->CMAR = (uint32_t)rx_buffer;
    DMA1_Channel5->CNDTR = RX_BUFFER_SIZE;
    // MINC: 内存增量, CIRC: 循环模式, PL: 中等优先级
    DMA1_Channel5->CCR = DMA_CCR_MINC | DMA_CCR_CIRC | DMA_CCR_PL_0;
    DMA1_Channel5->CCR |= DMA_CCR_EN;

    // 4. USART1 配置 (64MHz, 115200, 8N1)
    USART1->BRR = 0x022C; // 64MHz 下的 115200
    USART1->CR1 &= ~(USART_CR1_M | USART_CR1_PCE); // 8位数据, 无校验
    USART1->CR2 &= ~USART_CR2_STOP;                // 1个停止位
    
    // 使能：DMA接收 (DMAR), 空闲中断 (IDLEIE), 接收器 (RE), 发送器 (TE), 串口使能 (UE)
    USART1->CR3 |= USART_CR3_DMAR;
    USART1->CR1 |= USART_CR1_IDLEIE | USART_CR1_RE | USART_CR1_TE | USART_CR1_UE;

    // 5. NVIC 配置 (使能串口中断)
    NVIC_EnableIRQ(USART1_IRQn);
}

// 串口1中断服务函数
void USART1_IRQHandler(void) {
    // 检查是否为空闲中断标志
    if (USART1->SR & USART_SR_IDLE) {
        // 清除 IDLE 标志位：先读 SR，再读 DR
        uint32_t temp;
        temp = USART1->SR;
        temp = USART1->DR;

        // 计算收到的字节数
        // CNDTR 在传输过程中是递减的
        uint16_t received_len = RX_BUFFER_SIZE - DMA1_Channel5->CNDTR;

        if (received_len > 0) {
            // 通过 a_printf 打印出来
            a_printf("\r\nRecv %d bytes: ", received_len);
            
            // 这里为了简单直接打印 buffer 前部内容（如果是循环模式且数据溢出需处理偏移）
            for(int i = 0; i < received_len; i++) {
                USART1_SendChar(rx_buffer[i]);
            }
            
            // 处理完后，为了下次准确接收，手动重置 DMA 计数器
            DMA1_Channel5->CCR &= ~DMA_CCR_EN;       // 关闭通道
            DMA1_Channel5->CNDTR = RX_BUFFER_SIZE;    // 重装计数
            DMA1_Channel5->CCR |= DMA_CCR_EN;        // 重新开启
        }
    }
}

