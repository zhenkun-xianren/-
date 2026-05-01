#include "base_timer.h"
#include "system.h"
#include "main.h"

#ifdef OS_FREERTOS
    #include "FreeRTOS.h"
    #include "task.h"
    #include "semphr.h"
    extern SemaphoreHandle_t xUsart3ParseSemaphore; // 串口3解析信号量     
#endif

uint32_t Tick = 0;

/***************************************
 * 时钟控制寄存器(RCC_CR)
        CEN：使能计数器 位0 
        0：禁止计数器；1：使能计数器。
            注：在软件设置了CEN位后，外部时钟、门控模式和编码器模式才能工作。触发模式可以自动地通过硬件设置CEN位。在单脉冲模式下，当发生更新事件时，CEN被自动清除。
        DIR：方向 (Direction) 位4 
            0：计数器向上计数；1：计数器向下计数。注：当计数器配置为中央对齐模式或编码器模式时，该位为只读。
        CMS[1:0]：选择中央对齐模式 (Center-aligned mode selection) 位6:5 
            00：边沿对齐模式。计数器依据方向位(DIR)向上或向下计数。 01：中央对齐模式1。计数器交替地向上和向下计数。配置为输出的通道(TIMx_CCMRx寄存器中CCxS=00)的输出比较中断标志位，只在计数器向下计数时被设置。10：中央对齐模式2。计数器交替地向上和向下计数。配置为输出的通道(TIMx_CCMRx寄存器中CCxS=00)的输出比较中断标志位，只在计数器向上计数时被设置。11：中央对齐模式3。计数器交替地向上和向下计数。配置为输出的通道(TIMx_CCMRx寄存器中CCxS=00)的输出比较中断标志位，在计数器向上和向下计数时均被设置。注：在计数器开启时(CEN=1)，不允许从边沿对齐模式转换到中央对齐模式。 
        OPM：单脉冲模式 (One pulse mode) 位3 
            0：在发生更新事件时，计数器不停止； 1：在发生下一次更新事件(清除CEN位)时，计数器停止。
        
* 状态寄存器(TIMx_SR)
        UIF：更新中断标记 (Update interrupt flag) 位 0 
            当产生更新事件时该位由硬件置’1’。它由软件清’0’。
            0：无更新事件产生；
            1：更新中断等待响应。当寄存器被更新时该位由硬件置’1’：
            − 若TIMx_CR1寄存器的UDIS=0、URS=0，当TIMx_EGR寄存器的UG=1时产生更新事件(软件对计数器CNT重新初始化)；− 若TIMx_CR1寄存器的UDIS=0、URS=0，当计数器CNT被触发事件重初始化时产生更新事件。(参考同步控制寄存器的说明)           * 
   
 * 
*/

/**
 * @brief       基本定时器TIMX定时中断初始化函数
 * @note
 *              基本定时器的时钟来自APB1,当PPRE1 ≥ 2分频的时候
 *              基本定时器的时钟为APB1时钟的2倍, 而APB1为36M, 所以定时器时钟 = 72Mhz
 *              定时器溢出时间计算方法: Tout = ((arr + 1) * (psc + 1)) / Ft us.
 *              Ft=定时器工作频率,单位:Mhz
 *
 * @param       arr: 自动重装值。
 * @param       psc: 时钟预分频数
 * @retval      无
 */
void btim_timx_int_init(TIM_TypeDef *TIM,uint16_t arr, uint16_t psc)
{
    if(TIM == TIM2)RCC->APB1ENR |= RCC_APB1ENR_TIM2EN; //开启定时器2时钟
    if(TIM == TIM4)RCC->APB1ENR |= RCC_APB1ENR_TIM4EN; //开启定时器3时钟
    if (TIM == TIM3)RCC->APB1ENR |= RCC_APB1ENR_TIM3EN; //开启定时器3时钟
    

    TIM->ARR = arr;           /* 设定计数器自动重装值 */
    TIM->PSC = psc;           /* 设置预分频器  */
	 TIM->CNT = 0;           /* 设置预分频器  */
    TIM->CR1 &= ~TIM_CR1_CMS_Msk;   /*边沿计数*/
    TIM->CR1 &= ~TIM_CR1_DIR_Msk;   /*向上计数*/	
    TIM->CR1 |= TIM_CR1_OPM_Msk;   /*发送更新中断计时器不停止*/  
	TIM->EGR |= TIM_EGR_UG;    // 强制更新，让PSC/ARR立即装载
    TIM->SR &= ~TIM_SR_UIF;    // 清更新标志
    TIM->DIER |= TIM_DIER_UIE;      /* 允许更新中断 */

    if(TIM == TIM2)sys_nvic_init(10,0,TIM2_IRQn, 4);
    if(TIM == TIM4)sys_nvic_init(10,0,TIM4_IRQn, 4);
    if(TIM == TIM3)sys_nvic_init(10,0,TIM3_IRQn, 4);
    
    //TIM->CR1 |= TIM_CR1_CEN;       /* 使能定时器TIMX */
   
}


uint32_t tim3Tick = 0;
void TIM2_IRQHandler(void)
{
    /*对溢出中断进行处理*/
    if(TIM2->SR & TIM_SR_UIF)
	{	

	}
}
BaseType_t ret;

void TIM3_IRQHandler(void)
{
	BaseType_t xHigherPriorityTaskWoken = pdFALSE;
    /*对溢出中断进行处理*/
    if(TIM3->SR & TIM_SR_UIF)
	{	
		tim3Tick++;
		TIM3->SR &= ~TIM_SR_UIF;
        TIM3->CR1 &= ~TIM_CR1_CEN;  
        ret = xSemaphoreGiveFromISR(xUsart3ParseSemaphore, &xHigherPriorityTaskWoken);
	}
}


void TIM4_IRQHandler(void)
{
    /*对溢出中断进行处理*/
    if(TIM4->SR & TIM_SR_UIF)
	{
		Tick++;
		TIM4->SR &= ~TIM_SR_UIF;
	}
}

uint8_t Check_Timer_Updata(TIM_TypeDef *TIM)
{
    if(TIM->SR & TIM_SR_UIF)
	{
		TIM->SR &= ~TIM_SR_UIF;
		return 1;
	}
    else return 0;
}



