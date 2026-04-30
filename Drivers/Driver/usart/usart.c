#include "usart.h"
#include "system.h"
#include <stdarg.h>   // 必须包含，用于支持可变参数 (...)
#include <stdio.h>    // 必须包含，用于使用 vsprintf
#include "string.h"
#include "stdio.h"

#include "W25Q64.h"

#ifdef OS_FREERTOS
    #include "FreeRTOS.h"
    #include "task.h"
    #include "semphr.h"
	#include "timers.h"
    SemaphoreHandle_t xUsart3ParseSemaphore;
    TimerHandle_t xUsart3_timer;
    static SemaphoreHandle_t xUsart3BinarySemaphore;
    static SemaphoreHandle_t xUsart3PrintfMutex = NULL;
    extern QueueHandle_t W25Q64_Queue;
#endif

void USART3_Init(uint32_t sclk, uint32_t baudrate)
{
    RCC->APB1ENR |= RCC_APB1ENR_USART3EN;
    RCC->APB2ENR |= RCC_APB2ENR_IOPBEN;

    sys_gpio_set(USART3_TX_PORT, USART3_TX_PIN,SYS_GPIO_MODE_AF, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口TX脚 模式设置 */
    sys_gpio_set(USART3_RX_PORT, USART3_RX_PIN,SYS_GPIO_MODE_IN, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口RX脚 必须设置成输入模式 */

    uint32_t temp = (sclk * 1000000 + baudrate / 2) / baudrate;  /* 得到BRR, 采用四舍五入计算 */
    USART3->BRR = temp;//设置波特率
    USART3->CR1 &= ~USART_CR1_PCE_Msk;//无校验
    USART3->CR1 &= ~USART_CR1_M_Msk;//8数据 1停止
    USART3->CR1 |= USART_CR1_TE;//发送使能
    USART3->CR2 &= ~USART_CR2_STOP_Msk;
    //ESP01S_UART->CR1 |= USART_CR1_IDLEIE;

    /* 使能接收中断 */
	    USART3->CR1 |= USART_CR1_RE;
    //USART3->CR1 |= USART_CR1_IDLEIE;    /* TCIE = 1, 发送完成中断使能 */
    USART3->CR1 |= 1 << 5;    /* RXNEIE = 1, 接收缓冲区非空中断使能 */
    
    sys_nvic_init(15, 0, USART3_IRQn, 4); /* 组2，最低优先级 */


	USART3->CR1 |= USART_CR1_UE;//串口使能   

    #ifdef OS_FREERTOS
        xUsart3BinarySemaphore = xSemaphoreCreateBinary();
        xUsart3PrintfMutex = xSemaphoreCreateMutex();
    #endif

}

uint8_t usart3_rx_buf[20];
static uint8_t usart3_rx_cnt = 0;
static uint8_t usart3_idle_flag;

void USART3_IRQHandler(void)
{
    BaseType_t xHigherPriorityTaskWoken = pdFALSE; // 1. 初始化标志位
	uint8_t rxdata;
	if (USART3->SR & USART_SR_RXNE)                /* 接收到数据 */
    {
        rxdata = USART3->DR;
        if((TIM3->CR1 & TIM_CR1_CEN) == 0)
        {
            TIM3->SR &= ~TIM_SR_UIF; // 清除定时器中断标志位
            TIM3->CR1 |= TIM_CR1_CEN;       /* 使能定时器TIMX */
        }
        TIM3->CNT = 0;
        if (usart3_rx_cnt < USART3_RXBUFFERSIZE)
        {
            usart3_rx_buf[usart3_rx_cnt++] = rxdata;
        }
        else
        {
            usart3_rx_cnt = 0;
            memset(usart3_rx_buf, 0, sizeof(usart3_rx_buf));
        }
    }
}

void USART3_ParseDataTask(void *param)
{
    uint32_t valueToSend; 
    while (1)
    {
        xSemaphoreTake(xUsart3ParseSemaphore, 2000);
        usart3_rx_buf[usart3_rx_cnt] = '\0';
        if(strcmp((char*)usart3_rx_buf, "Read_Data") == 0)
        {
            valueToSend = W25Q64_READSTO_DATA;
            xQueueSend(W25Q64_Queue, &valueToSend, portMAX_DELAY);
        }
        else if(strcmp((char*)usart3_rx_buf, "Clear_Data") == 0)
        {
            valueToSend = W25Q64_CLEAR_DATA;
            xQueueSend(W25Q64_Queue, &valueToSend, portMAX_DELAY);
        }
        memset(usart3_rx_buf, 0, sizeof(usart3_rx_buf));
        usart3_rx_cnt = 0;
    }
}


/**
  * @brief  底层发送一个字节 (寄存器阻塞方式)
  * @param  ch: 字符
  */
void Usart3_SendByte(uint8_t ch)
{
    // 将数据写入数据寄存器 (DR)
    USART3->DR = ch;
    
    // 等待发送完成
    // 检查 SR 寄存器的 TXE (Transmit Data Register Empty) 位 (bit7)
    // 当 TXE 为 1 时，表示数据寄存器已空，可以发送下一个字节
    while (!(USART3->SR & (1 << 7)));
}

/**
  * @brief  Usart3_printf 格式化打印函数
  * @param  fmt: 格式化字符串
  * @param  ... : 可变参数··
  */
void Usart3_printf(const char *fmt, ...)
{
     char *buf = ram_malloc(256);
    va_list args;       // 定义参数列表指针
    if (xUsart3PrintfMutex == NULL) return;

    // 【关键修改2】获取互斥锁
    // 等待时间设为 portMAX_DELAY 表示无限等待，确保拿到锁
    if (xSemaphoreTake(xUsart3PrintfMutex, portMAX_DELAY) == pdTRUE)
    {
        // 1. 处理可变参数
        va_start(args, fmt);
        vsprintf(buf, fmt, args); // 格式化字符串到 buf
        va_end(args);
    
        // 2. 循环发送
        for (int i = 0; buf[i] != '\0'; i++)
        {
            Usart3_SendByte(buf[i]);
        }
        xSemaphoreGive(xUsart3PrintfMutex);
    }
    ram_free(buf);
}

void usart3_timer_callback(void *param)
{
	char *res = strstr((char*)usart3_rx_buf,"Data");
	if(res != NULL)
	{
		Usart3_printf("OK\r\n");
	}
    usart3_rx_cnt = 0;
    memset(usart3_rx_buf, 0, sizeof(usart3_rx_buf));
	usart3_idle_flag = 0;
}


